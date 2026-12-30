#requires -Version 7.0
<#
.SYNOPSIS
    AX-033 multi-instance load/latency benchmark with PostgreSQL 16, two AgentX
    servers, the deterministic contract runtime and a synthetic 10k+ child-chunk
    knowledge base.

.DESCRIPTION
    Starts a disposable PostgreSQL 16 container (postgres:16-alpine, or
    pgvector/pgvector:pg16 when -IndexMode pgvector) and two
    agentx-server instances with agentx.runtime=contract and the contract
    embedding provider, so no external model calls or fees occur. It measures:
      1. concurrent run enqueue/execution across two workers with lease evidence,
      2. SSE first-event and terminal-event latency plus event-table DB poll QPS,
      3. concurrent approval decisions (approve/reject conflicts, 409 handling
         and the write-execution at-most-once ledger invariant),
      4. 10,000+ searchable child-chunk hybrid retrieval latency, JVM heap peak
         and the pure-JDBC pre-filter candidate-capacity boundary,
      5. a deterministic tail-target recall probe: known target documents are
         planted with unique marker tokens, the target chunk whose chunk_id
         rank is beyond maxCandidates (5000) is selected from SQL after
         ingestion, and both modes are compared on candidate coverage and
         tail-target recall.

    Hard gates are errorRate == 0, duplicateExecutions == 0 and
    unauthorizedHits == 0. In -IndexMode pgvector, tail-target recall and
    candidate coverage must both be 100%. The jdbc mode reports its lower
    baseline without failing the run. Latency figures are reported as baselines, not hard
    assertions. A sanitized benchmark.md and benchmark.json are written under
    target/verification/<run>/ (no tokens, passwords, prompts or raw model text).

    The approval benchmark uses the existing acceptance-only seeding endpoint
    (agentx.console.acceptance.enabled=true) because the contract runtime never
    invokes write tools. The write-execution ledger is still checked for the
    at-most-once invariant.

    The container and both server processes are removed in finally unless
    -Keep is supplied.

    When -ServerJar is omitted, the default is
    agentx-server/target/agentx-server-<root-pom-version>.jar. If that jar is
    missing, the script fails with instructions instead of silently using a
    stale server build; pass -ServerJar explicitly to override.

.EXAMPLE
    pwsh -NoProfile -File scripts/verify-load-benchmark.ps1

.EXAMPLE
    pwsh -NoProfile -File scripts/verify-load-benchmark.ps1 -IndexMode pgvector

.EXAMPLE
    pwsh -NoProfile -File scripts/verify-load-benchmark.ps1 -IndexMode pgvector -KnowledgeDocuments 32

.EXAMPLE
    pwsh -NoProfile -File scripts/verify-load-benchmark.ps1 -ServerJar agentx-server/target/agentx-server-0.301.0-SNAPSHOT.jar
#>
[CmdletBinding()]
param(
    [string]$ServerJar = '',
    [ValidateSet('jdbc', 'pgvector')]
    [string]$IndexMode = 'jdbc',
    [string]$PostgresImage = '',
    [int]$RunCount = 48,
    [int]$RunConcurrency = 16,
    [int]$SseCount = 8,
    [int]$ApprovalCount = 12,
    [int]$KnowledgeDocuments = 7,
    [int]$KnowledgeTailTargetDocuments = 12,
    [int]$KnowledgeQueryCount = 30,
    [int]$KnowledgeConcurrency = 4,
    [int]$IngestionTimeoutSeconds = 240,
    [int]$StartupTimeoutSeconds = 150,
    [switch]$Keep
)

$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($PostgresImage)) {
    $PostgresImage = if ($IndexMode -eq 'pgvector') {
        'pgvector/pgvector:pg16'
    } else {
        'postgres:16-alpine'
    }
}
if ($KnowledgeDocuments -lt 1) { throw '-KnowledgeDocuments must be positive' }
if ($KnowledgeTailTargetDocuments -lt 1) { throw '-KnowledgeTailTargetDocuments must be positive' }
$scriptStart = Get-Date
$repoRoot = Split-Path -Parent $PSScriptRoot
$helperPath = Join-Path $PSScriptRoot 'verify-load-benchmark-helper.mjs'

$tenant = 'tenant-bench'
$workspace = 'workspace-bench'
$benchUser = 'bench-owner'
$benchAgent = 'bench-agent'
$approverExternalId = 'bench-approver'
$pgUser = 'agentx'
$pgDb = 'agentx_bench'
$pgName = ''
$pgPort = 0
$pgStarted = $false
$runId = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
$runDir = Join-Path $repoRoot "target/verification/$runId"
$envNames = @()
$originalEnv = @{}
$serverProcA = $null
$serverProcB = $null

function New-BenchSecret {
    param([int]$Length = 32)
    $chars = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
    $bytes = New-Object byte[] $Length
    [System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
    $builder = [System.Text.StringBuilder]::new($Length)
    for ($i = 0; $i -lt $Length; $i++) {
        [void]$builder.Append($chars[$bytes[$i] % $chars.Length])
    }
    return $builder.ToString()
}

function Get-LoopbackPort {
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    $port = $listener.LocalEndpoint.Port
    $listener.Stop()
    return $port
}

function Assert-SafeId {
    param([string]$Value)
    if ([string]::IsNullOrWhiteSpace($Value) -or $Value -notmatch '^[A-Za-z0-9_\-]+$') {
        throw 'Unexpected identifier format from a synthetic API response'
    }
}

function Invoke-BenchSql {
    param([Parameter(Mandatory = $true)][string]$Sql)
    $psi = [System.Diagnostics.ProcessStartInfo]::new()
    $psi.FileName = 'docker'
    foreach ($argument in @(
        'exec', $script:pgName, 'psql', '-U', $script:pgUser, '-d', $script:pgDb,
        '-v', 'ON_ERROR_STOP=1', '-t', '-A', '-F', '|', '-c', $Sql
    )) {
        $psi.ArgumentList.Add($argument)
    }
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.StandardOutputEncoding = [System.Text.Encoding]::UTF8
    $psi.StandardErrorEncoding = [System.Text.Encoding]::UTF8
    $process = [System.Diagnostics.Process]::new()
    $process.StartInfo = $psi
    [void]$process.Start()
    $stdout = $process.StandardOutput.ReadToEnd()
    $stderr = $process.StandardError.ReadToEnd()
    $process.WaitForExit()
    if ($process.ExitCode -ne 0) {
        $safeError = ($stderr -split "`r?`n" | Select-Object -First 2) -join ' '
        throw "PostgreSQL helper query failed: $safeError"
    }
    return @($stdout -split "`r?`n" | Where-Object { $_ -ne '' })
}

function Invoke-BenchHttp {
    param(
        [string]$Method = 'GET',
        [Parameter(Mandatory = $true)][string]$Url,
        [hashtable]$Headers = @{},
        [string]$JsonBody = $null,
        [Microsoft.PowerShell.Commands.WebRequestSession]$Session = $null,
        [int]$TimeoutSec = 30
    )
    $params = @{
        Method = $Method
        Uri = $Url
        Headers = $Headers
        TimeoutSec = $TimeoutSec
        SkipHttpErrorCheck = $true
        ErrorAction = 'Stop'
        MaximumRedirection = 0
    }
    if ($null -ne $JsonBody) {
        $params.ContentType = 'application/json'
        $params.Body = $JsonBody
    }
    if ($null -ne $Session) {
        $params.WebSession = $Session
    }
    $response = Invoke-WebRequest @params
    $parsed = $null
    if ($response.Content) {
        try { $parsed = $response.Content | ConvertFrom-Json -Depth 16 } catch { $parsed = $null }
    }
    return [pscustomobject]@{ Status = [int]$response.StatusCode; Body = $parsed }
}

function Invoke-BenchHelper {
    param(
        [Parameter(Mandatory = $true)][string]$Command,
        [Parameter(Mandatory = $true)][System.Collections.IDictionary]$Payload,
        [int]$TimeoutMs = 120000
    )
    $json = $Payload | ConvertTo-Json -Depth 16 -Compress
    $psi = [System.Diagnostics.ProcessStartInfo]::new()
    $psi.FileName = $script:nodePath
    $psi.ArgumentList.Add($script:helperPath)
    $psi.ArgumentList.Add($Command)
    $psi.WorkingDirectory = $script:repoRoot
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.StandardOutputEncoding = [System.Text.Encoding]::UTF8
    $psi.StandardErrorEncoding = [System.Text.Encoding]::UTF8
    $process = [System.Diagnostics.Process]::new()
    $process.StartInfo = $psi
    [void]$process.Start()
    $stdoutTask = $process.StandardOutput.ReadToEndAsync()
    $stderrTask = $process.StandardError.ReadToEndAsync()
    $process.StandardInput.Write($json)
    $process.StandardInput.Close()
    if (-not $process.WaitForExit($TimeoutMs)) {
        try { $process.Kill($true) } catch { }
        throw "Load helper command '$Command' timed out after $TimeoutMs ms"
    }
    $stdout = $stdoutTask.GetAwaiter().GetResult()
    $stderr = $stderrTask.GetAwaiter().GetResult()
    if ($stderr) {
        foreach ($line in ($stderr -split "`r?`n" | Where-Object { $_.Trim() })) {
            Write-Host ("  [helper:{0}] {1}" -f $Command, $line)
        }
    }
    if ($process.ExitCode -ne 0) {
        throw "Load helper command '$Command' failed with exit code $($process.ExitCode)"
    }
    if ([string]::IsNullOrWhiteSpace($stdout)) {
        throw "Load helper command '$Command' returned no result"
    }
    return ($stdout | ConvertFrom-Json -Depth 32)
}

function Get-Stats {
    param([double[]]$Values)
    $clean = @($Values | Where-Object { $null -ne $_ -and -not [double]::IsNaN([double]$_) })
    if ($clean.Count -eq 0) {
        return [ordered]@{ count = 0; p50 = $null; p95 = $null; p99 = $null; max = $null }
    }
    $sorted = @($clean | Sort-Object)
    $p50 = $sorted[[math]::Min($sorted.Count - 1, [math]::Max(0, [math]::Ceiling(0.50 * $sorted.Count) - 1))]
    $p95 = $sorted[[math]::Min($sorted.Count - 1, [math]::Max(0, [math]::Ceiling(0.95 * $sorted.Count) - 1))]
    $p99 = $sorted[[math]::Min($sorted.Count - 1, [math]::Max(0, [math]::Ceiling(0.99 * $sorted.Count) - 1))]
    return [ordered]@{
        count = $sorted.Count
        p50 = [math]::Round([double]$p50, 3)
        p95 = [math]::Round([double]$p95, 3)
        p99 = [math]::Round([double]$p99, 3)
        max = [math]::Round([double]$sorted[$sorted.Count - 1], 3)
    }
}

function Get-RunEvidence {
    param([string]$SessionId)
    Assert-SafeId $SessionId
    $rows = @(Invoke-BenchSql -Sql @"
SELECT run_id, status, attempts, COALESCE(completed_at, 0), created_at,
       COALESCE((SELECT COUNT(*) FROM agentx_run_event e
                 WHERE e.run_id = r.run_id AND e.type = 'run.started'), 0),
       COALESCE((SELECT COUNT(*) FROM agentx_run_event e
                 WHERE e.run_id = r.run_id AND e.type IN ('run.completed', 'run.failed', 'run.cancelled')), 0)
FROM agentx_run r
WHERE session_id = '$SessionId'
ORDER BY created_at, run_id
"@)
    $items = @()
    foreach ($row in $rows) {
        $parts = $row -split '\|'
        if ($parts.Count -lt 7) { continue }
        $items += [pscustomobject]@{
            runId          = $parts[0]
            status         = $parts[1]
            attempts       = [int]$parts[2]
            completedAt    = [long]$parts[3]
            createdAt      = [long]$parts[4]
            startedEvents  = [int]$parts[5]
            terminalEvents = [int]$parts[6]
        }
    }
    return $items
}

function Get-DuplicateExecutions {
    param([object[]]$Evidence)
    return @($Evidence | Where-Object {
        $_.attempts -ne 1 -or $_.startedEvents -ne 1 -or $_.terminalEvents -ne 1
    }).Count
}

function Wait-ServerReady {
    param(
        [int]$Port,
        [System.Diagnostics.Process]$Process,
        [string]$Label,
        [string]$LogPath,
        [int]$TimeoutSeconds
    )
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        if ($Process.HasExited) {
            throw "Server $Label exited during startup (log: $(Split-Path -Leaf $LogPath))"
        }
        try {
            $response = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/healthz" -TimeoutSec 2 `
                -SkipHttpErrorCheck -ErrorAction Stop
            if ([int]$response.StatusCode -eq 200) { return }
        } catch {
            # still starting
        }
        Start-Sleep -Milliseconds 250
    }
    throw "Server $Label did not become healthy within $TimeoutSeconds seconds (log: $(Split-Path -Leaf $LogPath))"
}

function Start-BenchServer {
    param([int]$Port, [string]$Label)
    $stdout = Join-Path $script:runDir "server-$Label.out.log"
    $stderr = Join-Path $script:runDir "server-$Label.err.log"
    $arguments = "-Xms128m -Xmx1g -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError " +
        "-Xlog:gc:file=gc-$Label.log:time,uptime,level,tags " +
        "-jar `"$script:jarPath`" --server.port=$Port"
    $process = Start-Process -FilePath $script:javaPath -ArgumentList $arguments `
        -WorkingDirectory $script:runDir -RedirectStandardOutput $stdout `
        -RedirectStandardError $stderr -PassThru -WindowStyle Hidden
    return [pscustomobject]@{ Process = $process; Port = $Port; Label = $Label; StdOut = $stdout; StdErr = $stderr }
}

function New-SyntheticText {
    param([int]$DocumentIndex, [int]$Length)
    $phrase = "corpus$DocumentIndex ledger alpha beta gamma delta token vector hybrid retrieval ledger$DocumentIndex "
    $builder = [System.Text.StringBuilder]::new($Length + 128)
    while ($builder.Length -lt $Length) {
        [void]$builder.Append($phrase)
    }
    return $builder.ToString(0, $Length)
}

function Get-CandidateFilterSql {
    param(
        [string]$TenantId,
        [string]$WorkspaceId,
        [string]$KbId,
        [string]$EmbeddingModel,
        [int]$Dimensions,
        [string]$RolePredicate
    )
    return @"
FROM agentx_knowledge_chunk_index i
JOIN agentx_knowledge_chunk c
  ON c.chunk_id = i.chunk_id AND c.tenant_id = i.tenant_id
 AND c.workspace_id = i.workspace_id AND c.kb_id = i.kb_id
 AND c.document_id = i.document_id AND c.enabled = TRUE
JOIN agentx_knowledge_document d
  ON d.document_id = i.document_id AND d.tenant_id = i.tenant_id
 AND d.workspace_id = i.workspace_id AND d.kb_id = i.kb_id
 AND d.status = 'READY'
JOIN agentx_knowledge_base b
  ON b.tenant_id = i.tenant_id AND b.workspace_id = i.workspace_id
 AND b.kb_id = i.kb_id AND b.status = 'ACTIVE'
 AND b.embedding_model = i.embedding_model
LEFT JOIN agentx_knowledge_chunk pc
  ON pc.chunk_id = c.parent_chunk_id AND pc.tenant_id = c.tenant_id
 AND pc.workspace_id = c.workspace_id AND pc.kb_id = c.kb_id
 AND pc.enabled = TRUE
WHERE i.tenant_id = '$TenantId' AND i.workspace_id = '$WorkspaceId'
  AND i.enabled = TRUE
  AND i.embedding_model = '$EmbeddingModel' AND i.dimensions = $Dimensions
  AND i.content_sha256 = c.content_sha256
  AND (c.parent_chunk_id IS NULL OR pc.chunk_id IS NOT NULL)
  AND i.kb_id IN ('$KbId')
  AND $RolePredicate
"@
}

$candidateSelect = @"
SELECT i.chunk_id, c.parent_chunk_id, i.tenant_id, i.workspace_id,
       i.kb_id, i.document_id, d.filename AS document_name,
       c.heading_path, c.locator, c.content,
       COALESCE(pc.content, '') AS parent_content,
       i.embedding_model, i.dimensions, i.embedding_json,
       i.token_count, i.term_counts_json, i.content_sha256, i.indexed_at
"@

function Get-CandidateCount {
    param([string]$FilterSql, [string]$SelectSql)
    $count = @(Invoke-BenchSql -Sql "SELECT COUNT(*) FROM ($SelectSql $FilterSql ORDER BY i.chunk_id LIMIT 1) probe")
    if ($count.Count -eq 0) { return 0 }
    return [long]$count[0]
}

function Explain-CandidateQuery {
    param([string]$SelectSql, [string]$FilterSql, [int]$Limit)
    $sql = "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $SelectSql $FilterSql ORDER BY i.chunk_id LIMIT $Limit"
    $raw = @(Invoke-BenchSql -Sql $sql) -join "`n"
    $parsed = $raw | ConvertFrom-Json -Depth 32
    $root = $parsed[0]
    return [pscustomobject]@{
        executionMs = [double]$root.'Execution Time'
        planningMs  = [double]$root.'Planning Time'
        rows        = [long]$root.Plan.'Actual Rows'
    }
}

function Format-Ms {
    param($Stats)
    if ($null -eq $Stats -or $null -eq $Stats.p50) { return 'n/a' }
    return ("p50={0:N2} ms, p95={1:N2} ms, p99={2:N2} ms, max={3:N2} ms" -f `
        [double]$Stats.p50, [double]$Stats.p95, [double]$Stats.p99, [double]$Stats.max)
}

try {
    New-Item -ItemType Directory -Force -Path $runDir | Out-Null

    # ---------------------------------------------------------------- toolchain
    if ([string]::IsNullOrWhiteSpace($ServerJar)) {
        $targetDir = Join-Path $repoRoot 'agentx-server/target'
        $projectVersion = ''
        $rootPom = Join-Path $repoRoot 'pom.xml'
        if (Test-Path -LiteralPath $rootPom -PathType Leaf) {
            try {
                [xml]$pomXml = Get-Content -LiteralPath $rootPom -Raw
                $projectVersion = [string]$pomXml.project.version
            } catch {
                $projectVersion = ''
            }
        }
        if (-not [string]::IsNullOrWhiteSpace($projectVersion)) {
            $expectedJar = Join-Path $targetDir "agentx-server-$projectVersion.jar"
            if (-not (Test-Path -LiteralPath $expectedJar -PathType Leaf)) {
                throw "Current root pom version is $projectVersion but $expectedJar was not found. Build it (mvn -pl agentx-server -am -DskipTests package) or pass -ServerJar explicitly."
            }
            $ServerJar = $expectedJar
        } else {
            $newestJar = @(Get-ChildItem -LiteralPath $targetDir -Filter 'agentx-server-*.jar' |
                Sort-Object LastWriteTime -Descending | Select-Object -First 1)
            if ($newestJar.Count -eq 0) { throw 'no agentx-server jar found; pass -ServerJar' }
            $ServerJar = $newestJar[0].FullName
        }
    }
    if (-not [System.IO.Path]::IsPathRooted($ServerJar)) { $ServerJar = Join-Path $repoRoot $ServerJar }
    if (-not (Test-Path -LiteralPath $ServerJar -PathType Leaf)) { throw 'server jar not found' }
    $script:jarPath = (Resolve-Path -LiteralPath $ServerJar).Path
    $script:repoRoot = $repoRoot
    $script:helperPath = $helperPath
    $script:runDir = $runDir
    $script:pgUser = $pgUser
    $script:pgDb = $pgDb

    $nodeCommand = Get-Command node -ErrorAction Stop
    $script:nodePath = $nodeCommand.Source
    $nodeVersion = (& $script:nodePath --version 2>&1 | Out-String).Trim()
    if ($nodeVersion -notmatch '^v(\d+)\.') { throw 'node version could not be determined' }
    if ([int]$Matches[1] -lt 22) { throw 'the load benchmark helper requires Node 22 or newer' }

    $javaCommand = Get-Command java -ErrorAction Stop
    $script:javaPath = $javaCommand.Source
    $javaVersion = ((& $script:javaPath -version 2>&1 | Out-String) -split "`r?`n" | Select-Object -First 1).Trim()
    $jcmdCommand = Get-Command jcmd -ErrorAction SilentlyContinue
    if (-not $jcmdCommand) {
        $candidateJcmd = Join-Path (Split-Path -Parent $script:javaPath) 'jcmd.exe'
        if (Test-Path -LiteralPath $candidateJcmd -PathType Leaf) {
            $jcmdCommand = Get-Item -LiteralPath $candidateJcmd
        }
    }
    $jcmdPath = if ($jcmdCommand) { $jcmdCommand.Source } else { '' }
    if (-not $jcmdPath) { Write-Host 'WARNING: jcmd not found; JVM heap peak sampling will be reported as unavailable' }

    $dockerVersion = (& docker info --format '{{.ServerVersion}}' 2>&1 | Out-String).Trim()
    if ($LASTEXITCODE -ne 0) { throw 'Docker engine is not running. Start Docker Desktop and retry.' }

    $jarItem = Get-Item -LiteralPath $script:jarPath
    $jarSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $script:jarPath).Hash.ToLowerInvariant()

    # ----------------------------------------------------------------- secrets
    $signingSecret = New-BenchSecret 40
    $adminKey = New-BenchSecret 40
    $dbPassword = New-BenchSecret 32
    $adminPassword = New-BenchSecret 32
    $approverPassword = New-BenchSecret 32
    $ownerToken = ''
    $approverToken = ''
    $adminCsrf = ''
    $approverCsrf = ''
    $adminCookieHeader = ''
    $approverCookieHeader = ''

    Write-Host "Run ${runId}: starting disposable PostgreSQL 16 and two AgentX servers..."

    # -------------------------------------------------------------- PostgreSQL
    $pgPort = Get-LoopbackPort
    $script:pgPort = $pgPort
    $pgName = "agentx-bench-pg-$($runId.Substring($runId.Length - 8).ToLowerInvariant())"
    $script:pgName = $pgName
    & docker rm -f $pgName 2>$null | Out-Null
    & docker run -d --name $pgName `
        --shm-size=1g `
        -e "POSTGRES_DB=$pgDb" -e "POSTGRES_USER=$pgUser" -e "POSTGRES_PASSWORD=$dbPassword" `
        -p "${pgPort}:5432" $PostgresImage -c shared_preload_libraries=pg_stat_statements | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "docker run failed for $PostgresImage" }
    $pgStarted = $true
    $readyDeadline = (Get-Date).AddSeconds(90)
    $pgReady = $false
    while ((Get-Date) -lt $readyDeadline) {
        & docker exec $pgName pg_isready -U $pgUser -d $pgDb 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { $pgReady = $true; break }
        Start-Sleep -Milliseconds 500
    }
    if (-not $pgReady) { throw 'PostgreSQL container did not become ready within 90 seconds' }
    $statsAvailable = $false
    # The image entrypoint briefly starts an initialization server before the
    # final server with shared_preload_libraries is up; retry until the
    # extension can be created against the final server.
    $statsDeadline = (Get-Date).AddSeconds(60)
    while ((Get-Date) -lt $statsDeadline) {
        try {
            Invoke-BenchSql -Sql 'CREATE EXTENSION IF NOT EXISTS pg_stat_statements;' | Out-Null
            $preload = @(Invoke-BenchSql -Sql 'SHOW shared_preload_libraries;')
            if ($preload.Count -gt 0 -and $preload[0] -like '*pg_stat_statements*') {
                $statsAvailable = $true
                break
            }
        } catch {
            # final postgres server not ready yet
        }
        Start-Sleep -Milliseconds 500
    }
    if (-not $statsAvailable) {
        Write-Host 'WARNING: pg_stat_statements could not be enabled; DB polling QPS will be estimated'
    }

    # -------------------------------------------------------------- environment
    $envValues = [ordered]@{
        AGENTX_RUNTIME                              = 'contract'
        AGENTX_SIGNING_SECRET                       = $signingSecret
        AGENTX_ADMIN_KEY                            = $adminKey
        AGENTX_DB_URL                               = "jdbc:postgresql://127.0.0.1:$pgPort/$pgDb"
        AGENTX_DB_USER                              = $pgUser
        AGENTX_DB_PASSWORD                          = $dbPassword
        AGENTX_WORKER_ENABLED                       = 'true'
        AGENTX_WORKER_CONCURRENCY                   = '4'
        AGENTX_WORKER_POLL_INTERVAL_MS              = '20'
        AGENTX_WORKER_LEASE_TTL_MS                  = '15000'
        AGENTX_STREAM_POLL_INTERVAL_MS              = '100'
        AGENTX_EVENTS_PG_NOTIFY_ENABLED             = 'false'
        AGENTX_CONSOLE_ENABLED                      = 'true'
        AGENTX_CONSOLE_STATIC_DIR                   = $repoRoot
        AGENTX_CONSOLE_ADMIN_USERNAME               = 'bench-admin'
        AGENTX_CONSOLE_ADMIN_PASSWORD               = $adminPassword
        AGENTX_CONSOLE_TENANT_ID                    = $tenant
        AGENTX_CONSOLE_WORKSPACE_ID                 = $workspace
        AGENTX_CONSOLE_ACCEPTANCE_ENABLED           = 'true'
        AGENTX_CONSOLE_APPROVER_USERNAME            = 'bench-approver'
        AGENTX_CONSOLE_APPROVER_PASSWORD            = $approverPassword
        AGENTX_CONSOLE_APPROVER_TENANT_ID           = $tenant
        AGENTX_CONSOLE_APPROVER_WORKSPACE_ID        = $workspace
        AGENTX_CONSOLE_APPROVER_AGENT_ID            = $benchAgent
        AGENTX_CONSOLE_APPROVER_EXTERNAL_USER_ID    = $approverExternalId
        AGENTX_KNOWLEDGE_ENABLED                    = 'true'
        AGENTX_KNOWLEDGE_INGESTION_ENABLED          = 'true'
        AGENTX_KNOWLEDGE_INGESTION_BATCH_SIZE       = '4'
        AGENTX_KNOWLEDGE_INGESTION_POLL_INTERVAL_MS = '50'
        AGENTX_KNOWLEDGE_EMBEDDING_PROVIDER         = 'contract'
        AGENTX_KNOWLEDGE_EMBEDDING_MODEL            = 'contract-embedding'
        AGENTX_KNOWLEDGE_EMBEDDING_DIMENSIONS       = '128'
        AGENTX_KNOWLEDGE_RERANK_ENABLED             = 'false'
        AGENTX_KNOWLEDGE_INDEX_MODE                 = $IndexMode
        AGENTX_KNOWLEDGE_INDEX_DIMENSIONS           = '128'
        AGENTX_KNOWLEDGE_INDEX_HNSW_M               = '16'
        AGENTX_KNOWLEDGE_INDEX_HNSW_EF_CONSTRUCTION = '64'
        AGENTX_KNOWLEDGE_INDEX_EF_SEARCH            = '100'
        AGENTX_KNOWLEDGE_INDEX_ITERATIVE_SCAN       = 'true'
        AGENTX_KNOWLEDGE_INDEX_MAX_SCAN_TUPLES      = '20000'
        AGENTX_KNOWLEDGE_INDEX_EXACT_FALLBACK       = 'true'
    }
    $envNames = @($envValues.Keys)
    foreach ($name in $envNames) {
        $originalEnv[$name] = [System.Environment]::GetEnvironmentVariable($name)
        [System.Environment]::SetEnvironmentVariable($name, [string]$envValues[$name])
    }

    # ------------------------------------------------------------------ servers
    $portA = Get-LoopbackPort
    $portB = Get-LoopbackPort
    $script:baseA = "http://127.0.0.1:$portA"
    $script:baseB = "http://127.0.0.1:$portB"
    $serverA = Start-BenchServer -Port $portA -Label 'a'
    $serverProcA = $serverA.Process
    Wait-ServerReady -Port $portA -Process $serverProcA -Label 'a' -LogPath $serverA.StdErr -TimeoutSeconds $StartupTimeoutSeconds
    $serverB = Start-BenchServer -Port $portB -Label 'b'
    $serverProcB = $serverB.Process
    Wait-ServerReady -Port $portB -Process $serverProcB -Label 'b' -LogPath $serverB.StdErr -TimeoutSeconds $StartupTimeoutSeconds
    Write-Host "Both servers healthy on ports $portA and $portB."

    # ----------------------------------------------- tokens, console sessions
    $tokenBody = @{
        tenantId = $tenant; workspaceId = $workspace; externalUserId = $benchUser
        agentId = $benchAgent; ttlSeconds = 3600; roles = @()
    } | ConvertTo-Json -Compress
    $tokenResponse = Invoke-BenchHttp -Method Post -Url "$($script:baseA)/v1/embed-tokens" `
        -Headers @{ 'X-AgentX-Admin-Key' = $adminKey } -JsonBody $tokenBody
    if ($tokenResponse.Status -ne 200 -or -not $tokenResponse.Body.token) {
        throw "embed token issue failed with HTTP $($tokenResponse.Status)"
    }
    $ownerToken = [string]$tokenResponse.Body.token

    $adminLoginBody = @{ username = 'bench-admin'; password = $adminPassword } | ConvertTo-Json -Compress
    $adminLoginResponse = Invoke-WebRequest -Uri "$($script:baseA)/console/api/auth/login" -Method Post `
        -ContentType 'application/json' -Body $adminLoginBody -SessionVariable adminWeb `
        -SkipHttpErrorCheck -ErrorAction Stop
    if ([int]$adminLoginResponse.StatusCode -ne 200) {
        throw "console admin login failed with HTTP $([int]$adminLoginResponse.StatusCode)"
    }
    $adminLogin = $adminLoginResponse.Content | ConvertFrom-Json
    $adminCsrf = [string]$adminLogin.csrfToken
    # Console session cookies are scoped to Path=/console, so query the
    # CookieContainer with a URI under that path.
    $adminCookieHeader = $adminWeb.Cookies.GetCookieHeader([Uri]"$($script:baseA)/console/")
    if ([string]::IsNullOrWhiteSpace($adminCsrf) -or [string]::IsNullOrWhiteSpace($adminCookieHeader)) {
        throw 'console admin session did not return the expected CSRF/cookie material'
    }

    $approverLoginBody = @{ username = 'bench-approver'; password = $approverPassword } | ConvertTo-Json -Compress
    $approverLoginResponse = Invoke-WebRequest -Uri "$($script:baseB)/console/api/auth/approver/login" -Method Post `
        -ContentType 'application/json' -Body $approverLoginBody -SessionVariable approverWeb `
        -SkipHttpErrorCheck -ErrorAction Stop
    if ([int]$approverLoginResponse.StatusCode -ne 200) {
        throw "console approver login failed with HTTP $([int]$approverLoginResponse.StatusCode)"
    }
    $approverLogin = $approverLoginResponse.Content | ConvertFrom-Json
    $approverCsrf = [string]$approverLogin.csrfToken
    $approverCookieHeader = $approverWeb.Cookies.GetCookieHeader([Uri]"$($script:baseB)/console/")
    if ([string]::IsNullOrWhiteSpace($approverCsrf)) { throw 'approver session did not return a CSRF token' }
    $approverTokenResponse = Invoke-BenchHttp -Method Post -Url "$($script:baseB)/console/api/approvals/token" `
        -Headers @{ 'X-AgentX-CSRF-Token' = $approverCsrf } -Session $approverWeb
    if ($approverTokenResponse.Status -ne 200 -or -not $approverTokenResponse.Body.token) {
        throw "approver token issue failed with HTTP $($approverTokenResponse.Status)"
    }
    $approverToken = [string]$approverTokenResponse.Body.token

    $opsCount = 0
    $errorCount = 0
    $duplicateExecutions = 0
    $unauthorizedHits = 0
    $invariantViolations = 0
    $notes = [System.Collections.Generic.List[string]]::new()

    # -------------------------------------------------- 1. concurrent runs
    Write-Host 'Phase 1/4: concurrent run enqueue and dual-worker execution...'
    $runHelper = Invoke-BenchHelper -Command runs -TimeoutMs 180000 -Payload @{
        bases            = @($script:baseA, $script:baseB)
        token            = $ownerToken
        count            = $RunCount
        concurrency      = $RunConcurrency
        messagePrefix    = 'synthetic benchmark run '
        runTag           = "bench-$runId"
        waitTimeoutMs    = 120000
        pollConcurrency  = 24
    }
    $runSessionId = [string]$runHelper.sessionId
    Assert-SafeId $runSessionId
    $runEnqueueFailures = @($runHelper.enqueue | Where-Object { -not $_.ok }).Count
    $runTerminalFailures = @($runHelper.terminal | Where-Object { $_.status -ne 'succeeded' }).Count
    $opsCount += $RunCount
    $errorCount += $runEnqueueFailures + $runTerminalFailures
    $runEvidence = @(Get-RunEvidence -SessionId $runSessionId)
    if ($runEvidence.Count -ne $RunCount) {
        $errorCount += [math]::Abs($RunCount - $runEvidence.Count)
    }
    $runFailureEvidence = @($runEvidence | Where-Object { $_.status -ne 'SUCCEEDED' }).Count
    $runDuplicates = Get-DuplicateExecutions -Evidence $runEvidence
    $duplicateExecutions += $runDuplicates
    $runLatencies = @($runEvidence | Where-Object { $_.completedAt -gt 0 } |
        ForEach-Object { [double]($_.completedAt - $_.createdAt) })
    $runEnqueueLatencies = @($runHelper.enqueue | ForEach-Object { [double]$_.latencyMs })
    $runWindowMs = if ($runEvidence.Count -gt 0) {
        ([long](($runEvidence | Measure-Object -Property completedAt -Maximum).Maximum) -
         [long](($runEvidence | Measure-Object -Property createdAt -Minimum).Minimum))
    } else { 0 }
    $runThroughput = if ($runWindowMs -gt 0) { [math]::Round($runEvidence.Count / ($runWindowMs / 1000.0), 2) } else { $null }
    $runPhase = [ordered]@{
        requestedRuns          = $RunCount
        completedRuns          = $runEvidence.Count
        succeededRuns          = @($runEvidence | Where-Object { $_.status -eq 'SUCCEEDED' }).Count
        failedRuns             = $runFailureEvidence
        duplicateExecutions    = $runDuplicates
        throughputRunsPerSec   = $runThroughput
        enqueueLatencyMs       = Get-Stats -Values $runEnqueueLatencies
        queueCompletionLatencyMs = Get-Stats -Values $runLatencies
        phaseWallSeconds       = [math]::Round(($runHelper.elapsedMs / 1000.0), 3)
        attemptsDistribution   = @{}
    }
    foreach ($group in ($runEvidence | Group-Object -Property attempts)) {
        $runPhase.attemptsDistribution[[string]$group.Name] = $group.Count
    }

    # --------------------------------------------- dual-worker lease evidence
    $probeCount = 8
    $probe = Invoke-BenchHelper -Command enqueue -TimeoutMs 60000 -Payload @{
        bases         = @($script:baseA, $script:baseB)
        token         = $ownerToken
        count         = $probeCount
        concurrency   = 8
        messagePrefix = 'slow:lease-probe-'
        runTag        = "lease-$runId"
        sessionTitle  = 'lease probe'
    }
    $probeSessionId = [string]$probe.sessionId
    Assert-SafeId $probeSessionId
    $opsCount += $probeCount
    $errorCount += @($probe.results | Where-Object { -not $_.ok }).Count
    Start-Sleep -Milliseconds 700
    $leaseOwners = @{}
    $maxConcurrentRunning = 0
    for ($sample = 0; $sample -lt 40; $sample++) {
        $owners = @(Invoke-BenchSql -Sql "SELECT COALESCE(lease_owner, '') FROM agentx_run WHERE session_id = '$probeSessionId' AND status = 'RUNNING' AND lease_owner IS NOT NULL")
        if ($owners.Count -gt $maxConcurrentRunning) { $maxConcurrentRunning = $owners.Count }
        foreach ($owner in $owners) {
            if (-not [string]::IsNullOrWhiteSpace($owner)) { $leaseOwners[$owner] = 1 }
        }
        Start-Sleep -Milliseconds 50
    }
    $dualWorkerObserved = ($leaseOwners.Count -ge 2)
    if (-not $dualWorkerObserved) { $errorCount += 1; $invariantViolations += 1 }
    foreach ($item in @($probe.results | Where-Object { $_.runId })) {
        $base = if ($item.index % 2 -eq 0) { $script:baseA } else { $script:baseB }
        Invoke-BenchHttp -Method Post -Url "$base/v1/runs/$($item.runId)/cancel" `
            -Headers @{ Authorization = "Bearer $ownerToken" } | Out-Null
    }
    $probeDeadline = (Get-Date).AddSeconds(25)
    $probeEvidence = @()
    do {
        $probeEvidence = @(Get-RunEvidence -SessionId $probeSessionId)
        $probePending = @($probeEvidence | Where-Object { $_.status -notin @('SUCCEEDED', 'FAILED', 'CANCELLED') })
        if ($probeEvidence.Count -ge $probeCount -and $probePending.Count -eq 0) { break }
        Start-Sleep -Milliseconds 200
    } while ((Get-Date) -lt $probeDeadline)
    $probeDuplicates = Get-DuplicateExecutions -Evidence $probeEvidence
    $duplicateExecutions += $probeDuplicates
    $probeFailed = @($probeEvidence | Where-Object { $_.status -eq 'FAILED' -or $_.status -notin @('SUCCEEDED', 'FAILED', 'CANCELLED') }).Count
    $errorCount += $probeFailed
    $probeStatuses = @{}
    foreach ($group in ($probeEvidence | Group-Object -Property status)) {
        $probeStatuses[[string]$group.Name] = $group.Count
    }
    $leaseEvidence = [ordered]@{
        probeRuns                = $probeCount
        distinctWorkersObserved  = $leaseOwners.Count
        maxConcurrentRunningRuns = $maxConcurrentRunning
        dualWorkerObserved       = $dualWorkerObserved
        cancelled                = ($probeStatuses['CANCELLED'] ?? 0)
        duplicateExecutions      = $probeDuplicates
        statusCounts             = $probeStatuses
    }

    # ------------------------------------------------------- 2. SSE latency
    Write-Host 'Phase 2/4: SSE first/terminal event latency and DB polling...'
    $statsResetOk = $false
    if ($statsAvailable) {
        try { Invoke-BenchSql -Sql 'SELECT pg_stat_statements_reset();' | Out-Null; $statsResetOk = $true } catch { $statsAvailable = $false }
    }
    $sseStarted = Get-Date
    $sseHelper = Invoke-BenchHelper -Command sse -TimeoutMs 120000 -Payload @{
        bases            = @($script:baseA, $script:baseB)
        token            = $ownerToken
        count            = $SseCount
        messagePrefix    = 'bench-sse-'
        runTag           = "sse-$runId"
        streamTimeoutMs  = 30000
    }
    $sseWindowSeconds = ((Get-Date) - $sseStarted).TotalSeconds
    $sseSessionId = [string]$sseHelper.sessionId
    Assert-SafeId $sseSessionId
    $sseEventSelectCalls = $null
    if ($statsAvailable) {
        try {
            $callRows = @(Invoke-BenchSql -Sql "SELECT COALESCE(SUM(calls), 0) FROM pg_stat_statements WHERE btrim(query) ILIKE 'select%' AND query ILIKE '%agentx_run_event%'")
            if ($callRows.Count -gt 0) { $sseEventSelectCalls = [long]$callRows[0] }
        } catch { $statsAvailable = $false }
    }
    $sseEventQps = if ($null -ne $sseEventSelectCalls -and $sseWindowSeconds -gt 0) {
        [math]::Round($sseEventSelectCalls / $sseWindowSeconds, 2)
    } else { $null }
    $sseEstimatedQps = [math]::Round($SseCount * (1000.0 / 100.0), 2)

    $sseEvidence = @(Get-RunEvidence -SessionId $sseSessionId)
    $opsCount += $SseCount
    $sseDuplicateCount = Get-DuplicateExecutions -Evidence $sseEvidence
    $duplicateExecutions += $sseDuplicateCount
    $sseDbEvents = @(Invoke-BenchSql -Sql @"
SELECT e.run_id, e.sequence, e.type, e.occurred_at
FROM agentx_run_event e
JOIN agentx_run r ON r.run_id = e.run_id
WHERE r.session_id = '$sseSessionId'
ORDER BY e.run_id, e.sequence
"@)
    $eventTimes = @{}
    $eventCountsByRun = @{}
    foreach ($row in $sseDbEvents) {
        $parts = $row -split '\|'
        if ($parts.Count -lt 4) { continue }
        $eventRun = $parts[0]
        if (-not $eventTimes.ContainsKey($eventRun)) { $eventTimes[$eventRun] = @{}; $eventCountsByRun[$eventRun] = 0 }
        $eventTimes[$eventRun][[long]$parts[1]] = [long]$parts[3]
        $eventCountsByRun[$eventRun] = [int]$eventCountsByRun[$eventRun] + 1
    }
    $sseFirstLatencies = @()
    $sseTerminalLatencies = @()
    $sseStreamsComplete = 0
    $sseErrors = 0
    $sseEventsObserved = 0
    $sseErrorKinds = @{}
    foreach ($result in @($sseHelper.results)) {
        if ($result.error) {
            $sseErrors++
            $key = [string]$result.error
            $sseErrorKinds[$key] = 1 + [int]($sseErrorKinds[$key] ?? 0)
            continue
        }
        if (-not $result.first -or -not $result.terminal) {
            $sseErrors++
            $sseErrorKinds['missing_event'] = 1 + [int]($sseErrorKinds['missing_event'] ?? 0)
            continue
        }
        $runKey = [string]$result.runId
        if (-not $eventTimes.ContainsKey($runKey)) {
            $sseErrors++
            $sseErrorKinds['missing_db_events'] = 1 + [int]($sseErrorKinds['missing_db_events'] ?? 0)
            continue
        }
        $firstSeq = [long]$result.first.sequence
        $terminalSeq = [long]$result.terminal.sequence
        if (-not $eventTimes[$runKey].ContainsKey($firstSeq) -or -not $eventTimes[$runKey].ContainsKey($terminalSeq)) {
            $sseErrors++
            $sseErrorKinds['sequence_not_in_db'] = 1 + [int]($sseErrorKinds['sequence_not_in_db'] ?? 0)
            continue
        }
        if ($result.terminal.type -ne 'run.completed') {
            $sseErrors++
            $sseErrorKinds['terminal_not_completed'] = 1 + [int]($sseErrorKinds['terminal_not_completed'] ?? 0)
        }
        if ([int]$result.eventCount -ne [int]$eventCountsByRun[$runKey]) {
            $sseErrors++
            $sseErrorKinds['event_count_mismatch'] = 1 + [int]($sseErrorKinds['event_count_mismatch'] ?? 0)
        }
        if ([int]$result.parseErrors -gt 0) {
            $sseErrors++
            $sseErrorKinds['sse_parse_error'] = 1 + [int]($sseErrorKinds['sse_parse_error'] ?? 0)
        }
        $sseEventsObserved += [int]$result.eventCount
        $sseFirstLatencies += [double]([double]$result.first.receivedAtMs - [double]$eventTimes[$runKey][$firstSeq])
        $sseTerminalLatencies += [double]([double]$result.terminal.receivedAtMs - [double]$eventTimes[$runKey][$terminalSeq])
        $sseStreamsComplete++
    }
    $errorCount += $sseErrors
    $sseFailedRuns = @($sseEvidence | Where-Object { $_.status -ne 'SUCCEEDED' }).Count
    if ($sseEvidence.Count -ne $SseCount) { $errorCount += [math]::Abs($SseCount - $sseEvidence.Count) }
    $errorCount += $sseFailedRuns
    $ssePhase = [ordered]@{
        streamsRequested      = $SseCount
        streamsComplete       = $sseStreamsComplete
        streamsWithErrors     = $sseErrors
        eventsObserved        = $sseEventsObserved
        firstEventLatencyMs   = Get-Stats -Values $sseFirstLatencies
        terminalEventLatencyMs = Get-Stats -Values $sseTerminalLatencies
        duplicateExecutions   = $sseDuplicateCount
        dbPolling             = [ordered]@{
            measuredEventSelectCalls = $sseEventSelectCalls
            windowSeconds            = [math]::Round($sseWindowSeconds, 3)
            eventTableSelectQps      = $sseEventQps
            perStreamPollQps         = if ($null -ne $sseEventQps) { [math]::Round($sseEventQps / [math]::Max(1, $SseCount), 2) } else { $null }
            configuredPollIntervalMs = 100
            estimatedQpsAtConfiguredInterval = $sseEstimatedQps
            measured                 = ($null -ne $sseEventSelectCalls)
            note                     = 'SELECT calls touching agentx_run_event during the SSE window, from pg_stat_statements; worker polling of agentx_run is not included.'
        }
        errorKinds            = $sseErrorKinds
    }

    # ------------------------------------ 3. approval concurrent decisions
    Write-Host 'Phase 3/4: concurrent write-approval decisions...'
    $approvalSeeds = @()
    $seedAttempts = 0
    $seedRetries = 0
    for ($i = 0; $i -lt $ApprovalCount; $i++) {
        $seeded = $false
        # Widely spaced workers (20 ms in this benchmark) can occasionally
        # claim the seed's queued run between start and claim inside the
        # acceptance seed endpoint, which makes that seed return a conflict.
        # Retry with a fresh run; the raced run is simply executed normally.
        for ($attempt = 0; $attempt -lt 4 -and -not $seeded; $attempt++) {
            $seedAttempts += 1
            if ($attempt -gt 0) {
                $seedRetries += 1
                Start-Sleep -Milliseconds 150
            }
            $seedResponse = Invoke-BenchHttp -Method Post -Url "$($script:baseA)/console/api/acceptance/approvals" `
                -Headers @{ 'X-AgentX-CSRF-Token' = $adminCsrf } -JsonBody '{"agentId":"bench-agent"}' -Session $adminWeb
            if ($seedResponse.Status -eq 200 -and $seedResponse.Body.approvalId -and $seedResponse.Body.runId) {
                $approvalSeeds += [pscustomobject]@{
                    runId      = [string]$seedResponse.Body.runId
                    approvalId = [string]$seedResponse.Body.approvalId
                    mode       = if ($i % 2 -eq 0) { 'approve' } else { 'mixed' }
                }
                $opsCount += 1
                $seeded = $true
            }
        }
        if (-not $seeded) {
            $errorCount += 1
        }
    }
    $approvalDecisionRequests = 0
    $conflict409 = 0
    $ok200 = 0
    $otherStatuses = 0
    $approvalExpectedStatusPatternOk = $true
    $approvalStatusDetails = @()
    $approvalDecisionEventsOk = $true
    $writeExecutionMaxPerApproval = 0
    $writeExecutionTotal = 0
    $writeExecutionDuplicateApprovals = 0
    $approvalStatusCounts = @{}
    if ($approvalSeeds.Count -gt 0) {
        $approvalHelper = Invoke-BenchHelper -Command approvals -TimeoutMs 60000 -Payload @{
            bases     = @($script:baseA, $script:baseB)
            token     = $approverToken
            approvals = @($approvalSeeds | ForEach-Object { @{ runId = $_.runId; approvalId = $_.approvalId; mode = $_.mode } })
        }
        $responses = @($approvalHelper.responses)
        $approvalDecisionRequests = $responses.Count
        $opsCount += $approvalDecisionRequests
        foreach ($response in $responses) {
            if ($response.status -eq 200) { $ok200++ }
            elseif ($response.status -eq 409) { $conflict409++ }
            else { $otherStatuses++ }
        }
        for ($i = 0; $i -lt $approvalSeeds.Count; $i++) {
            $mine = @($responses | Where-Object { $_.approvalIndex -eq $i })
            $my200 = @($mine | Where-Object { $_.status -eq 200 }).Count
            $my409 = @($mine | Where-Object { $_.status -eq 409 }).Count
            $myOther = @($mine | Where-Object { $_.status -ne 200 -and $_.status -ne 409 }).Count
            $expected409 = if ($approvalSeeds[$i].mode -eq 'mixed') { 2 } else { 0 }
            $expected200 = if ($approvalSeeds[$i].mode -eq 'mixed') { 2 } else { 4 }
            if ($my409 -ne $expected409 -or $my200 -ne $expected200 -or $myOther -ne 0) {
                $approvalExpectedStatusPatternOk = $false
            }
            $approvalStatusDetails += [ordered]@{
                mode      = $approvalSeeds[$i].mode
                http200   = $my200
                http409   = $my409
                otherHttp = $myOther
            }
        }
        if ($otherStatuses -gt 0 -or -not $approvalExpectedStatusPatternOk) {
            $errorCount += 1
            $invariantViolations += 1
        }
        $idList = ($approvalSeeds | ForEach-Object { Assert-SafeId $_.runId; "'$($_.runId)'" }) -join ','
        $approvalRows = @(Invoke-BenchSql -Sql @"
SELECT a.approval_id, a.status,
       COALESCE((SELECT COUNT(*) FROM agentx_run_event e
                 WHERE e.run_id = a.run_id AND e.type = 'approval.decided'), 0),
       COALESCE((SELECT COUNT(*) FROM agentx_write_execution w
                 WHERE w.approval_id = a.approval_id), 0)
FROM agentx_tool_approval a
WHERE a.run_id IN ($idList)
"@)
        $approvalMap = @{}
        foreach ($row in $approvalRows) {
            $parts = $row -split '\|'
            if ($parts.Count -lt 4) { continue }
            $approvalMap[$parts[0]] = [pscustomobject]@{
                status         = $parts[1]
                decisionEvents = [int]$parts[2]
                executions     = [int]$parts[3]
            }
        }
        foreach ($seed in $approvalSeeds) {
            $found = $approvalMap[$seed.approvalId]
            if ($null -eq $found) {
                $approvalDecisionEventsOk = $false
                $invariantViolations += 1
                continue
            }
            if ($found.status -notin @('APPROVED', 'REJECTED')) {
                $approvalDecisionEventsOk = $false
                $invariantViolations += 1
            }
            if ($seed.mode -eq 'approve' -and $found.status -ne 'APPROVED') {
                $approvalDecisionEventsOk = $false
                $invariantViolations += 1
            }
            if ($found.decisionEvents -ne 1) {
                $approvalDecisionEventsOk = $false
                $invariantViolations += 1
            }
            if ($found.executions -gt 1) {
                $writeExecutionDuplicateApprovals += 1
                $invariantViolations += 1
            }
            if ($found.executions -gt $writeExecutionMaxPerApproval) {
                $writeExecutionMaxPerApproval = $found.executions
            }
            $writeExecutionTotal += $found.executions
            $approvalStatusCounts[$found.status] = 1 + [int]($approvalStatusCounts[$found.status] ?? 0)
        }
        if (-not $approvalDecisionEventsOk) { $errorCount += 1 }
        $errorCount += $writeExecutionDuplicateApprovals
        $duplicateExecutions += $writeExecutionDuplicateApprovals
        $ledgerConstraintRows = @(Invoke-BenchSql -Sql "SELECT COUNT(*) FROM pg_constraint WHERE conrelid = 'agentx_write_execution'::regclass AND contype = 'u' AND pg_get_constraintdef(oid) LIKE '%(approval_id)%'")
        $ledgerUniqueApprovalConstraint = ($ledgerConstraintRows.Count -gt 0 -and [int]$ledgerConstraintRows[0] -ge 1)
        if (-not $ledgerUniqueApprovalConstraint) {
            $errorCount += 1
            $invariantViolations += 1
        }
    } else {
        $approvalExpectedStatusPatternOk = $false
        $errorCount += 1
        $invariantViolations += 1
        $ledgerUniqueApprovalConstraint = $false
    }
    $approvalsPhase = [ordered]@{
        seededApprovals             = $approvalSeeds.Count
        seedAttempts                = $seedAttempts
        seedRetries                 = $seedRetries
        decisionRequests            = $approvalDecisionRequests
        http200                     = $ok200
        conflict409                 = $conflict409
        otherHttp                   = $otherStatuses
        expectedStatusPatternOk     = $approvalExpectedStatusPatternOk
        statusPatterns              = $approvalStatusDetails
        finalApprovalStatuses       = $approvalStatusCounts
        approvalDecisionEventsPerApproval = 'expected 1 for every approval'
        approvalDecisionEventInvariantOk = $approvalDecisionEventsOk
        writeExecutionsPerApprovalMax = $writeExecutionMaxPerApproval
        writeExecutionRowsTotal     = $writeExecutionTotal
        writeExecutionAtMostOnce    = ($writeExecutionDuplicateApprovals -eq 0)
        writeExecutionDuplicateApprovals = $writeExecutionDuplicateApprovals
        writeExecutionLedgerUniqueApprovalConstraint = $ledgerUniqueApprovalConstraint
        seedingFacility             = 'agentx.console.acceptance.enabled=true (acceptance-only PENDING approval seed; no write tool invocation)'
    }
    $notes.Add('The contract runtime never invokes write tools. Approval concurrency uses the existing acceptance-only seeding endpoint; no HTTP write tool was executed. The write-execution ledger (unique approval_id) is checked for the at-most-once invariant and observed rows per approval are reported.')

    # ------------------------------------------- 4. knowledge hybrid retrieval
    Write-Host 'Phase 4/4: synthetic 10k+ child-chunk knowledge ingestion and hybrid retrieval...'
    $mainKbBody = @{
        name = 'bench-main-kb'; description = 'synthetic AX-033 benchmark corpus'
        maxParentChars = 1200; maxChildChars = 350; overlapChars = 40; allowedRoles = @()
    } | ConvertTo-Json -Compress
    $mainKbResponse = Invoke-BenchHttp -Method Post -Url "$($script:baseA)/console/api/knowledge-bases" `
        -Headers @{ 'X-AgentX-CSRF-Token' = $adminCsrf } -JsonBody $mainKbBody -Session $adminWeb
    if ($mainKbResponse.Status -ne 201 -or -not $mainKbResponse.Body.kbId) {
        throw "knowledge base creation failed with HTTP $($mainKbResponse.Status)"
    }
    $mainKbId = [string]$mainKbResponse.Body.kbId
    Assert-SafeId $mainKbId
    $embeddingModel = [string]$mainKbResponse.Body.embeddingModel
    if ([string]::IsNullOrWhiteSpace($embeddingModel)) { $embeddingModel = 'contract-embedding' }
    if ($embeddingModel -notmatch '^[A-Za-z0-9._:\-]+$') {
        throw 'unexpected embedding model name returned by the knowledge API'
    }
    $embeddingDimensions = 128
    $defaultMaxCandidates = 5000
    $publicRoles = "b.allowed_roles_json = '[]'"

    $privateKbBody = @{
        name = 'bench-private-kb'; description = 'synthetic role-isolation probe corpus'
        maxParentChars = 1200; maxChildChars = 350; overlapChars = 40; allowedRoles = @('bench-reader')
    } | ConvertTo-Json -Compress
    $privateKbResponse = Invoke-BenchHttp -Method Post -Url "$($script:baseA)/console/api/knowledge-bases" `
        -Headers @{ 'X-AgentX-CSRF-Token' = $adminCsrf } -JsonBody $privateKbBody -Session $adminWeb
    if ($privateKbResponse.Status -ne 201 -or -not $privateKbResponse.Body.kbId) {
        throw "private knowledge base creation failed with HTTP $($privateKbResponse.Status)"
    }
    $privateKbId = [string]$privateKbResponse.Body.kbId
    Assert-SafeId $privateKbId

    $corpusLength = 480000
    $mainDocuments = @()
    for ($documentIndex = 0; $documentIndex -lt $KnowledgeDocuments; $documentIndex++) {
        $mainDocuments += @{
            filename = "bench-doc-$documentIndex.txt"
            content  = New-SyntheticText -DocumentIndex $documentIndex -Length $corpusLength
        }
    }
    # Deterministic tail-target documents: each marker is a unique lowercase
    # token and each document stays under maxChildChars so it yields exactly
    # one searchable child chunk. The chunk_id rank is determined from SQL
    # after ingestion (chunk ids are content-derived hashes).
    $tailMarkers = @()
    for ($targetIndex = 0; $targetIndex -lt $KnowledgeTailTargetDocuments; $targetIndex++) {
        $marker = 'axbenchmarker{0:d2}' -f $targetIndex
        $tailMarkers += $marker
        $targetContent = (($marker + ' ') * 14).Trim()
        $mainDocuments += @{
            filename = "bench-tail-target-$targetIndex.txt"
            content  = $targetContent
        }
    }
    $mainDocumentCount = $KnowledgeDocuments + $KnowledgeTailTargetDocuments
    $ingestStarted = Get-Date
    $uploadMain = Invoke-BenchHelper -Command upload -TimeoutMs 180000 -Payload @{
        baseUrl     = $script:baseA
        kbId        = $mainKbId
        cookie      = $adminCookieHeader
        csrf        = $adminCsrf
        documents   = $mainDocuments
        concurrency = 2
    }
    $opsCount += $mainDocumentCount
    $uploadMainFailures = @($uploadMain.results | Where-Object { $_.status -ne 201 }).Count
    $errorCount += $uploadMainFailures
    $privateText = "private needle confidentialneedle marker ledger alpha beta gamma delta token. " * 80
    $uploadPrivate = Invoke-BenchHelper -Command upload -TimeoutMs 60000 -Payload @{
        baseUrl     = $script:baseA
        kbId        = $privateKbId
        cookie      = $adminCookieHeader
        csrf        = $adminCsrf
        documents   = @(@{ filename = 'bench-private.txt'; content = $privateText })
        concurrency = 1
    }
    $opsCount += 1
    if (@($uploadPrivate.results | Where-Object { $_.status -ne 201 }).Count -gt 0) { $errorCount += 1 }

    $ingestDeadline = (Get-Date).AddSeconds($IngestionTimeoutSeconds)
    $readyMain = 0
    $failedMain = 0
    $childCount = 0
    $indexCount = 0
    $readyPrivate = 0
    $childPrivate = 0
    $indexPrivate = 0
    $ingestionComplete = $false
    do {
        $countRow = @(Invoke-BenchSql -Sql @"
SELECT
 (SELECT COUNT(*) FROM agentx_knowledge_document WHERE kb_id = '$mainKbId' AND status = 'READY'),
 (SELECT COUNT(*) FROM agentx_knowledge_document WHERE kb_id = '$mainKbId' AND status = 'FAILED'),
 (SELECT COUNT(*) FROM agentx_knowledge_chunk WHERE kb_id = '$mainKbId' AND parent_chunk_id IS NOT NULL),
 (SELECT COUNT(*) FROM agentx_knowledge_chunk_index WHERE kb_id = '$mainKbId'),
 (SELECT COUNT(*) FROM agentx_knowledge_document WHERE kb_id = '$privateKbId' AND status = 'READY'),
 (SELECT COUNT(*) FROM agentx_knowledge_chunk WHERE kb_id = '$privateKbId' AND parent_chunk_id IS NOT NULL),
 (SELECT COUNT(*) FROM agentx_knowledge_chunk_index WHERE kb_id = '$privateKbId')
"@)
        if ($countRow.Count -gt 0) {
            $p = $countRow[0] -split '\|'
            if ($p.Count -ge 7) {
                $readyMain = [int]$p[0]; $failedMain = [int]$p[1]
                $childCount = [long]$p[2]; $indexCount = [long]$p[3]
                $readyPrivate = [int]$p[4]; $childPrivate = [long]$p[5]; $indexPrivate = [long]$p[6]
            }
        }
        if ($readyMain -eq $mainDocumentCount -and $childCount -ge 10000 -and $indexCount -eq $childCount -and
            $readyPrivate -eq 1 -and $childPrivate -gt 0 -and $indexPrivate -eq $childPrivate) {
            $ingestionComplete = $true
            break
        }
        if ($failedMain -gt 0) { break }
        Start-Sleep -Milliseconds 500
    } while ((Get-Date) -lt $ingestDeadline)
    $ingestSeconds = ((Get-Date) - $ingestStarted).TotalSeconds
    if (-not $ingestionComplete) {
        $errorCount += 1
        $invariantViolations += 1
    }
    $errorCount += $failedMain
    # Remove stale-stats noise from the first benchmark queries: auto-analyze
    # typically runs a few seconds after this bulk ingest, and until it does,
    # the planner can choose a nested-loop plan with millions of buffer hits.
    # This is a benchmark normalization step, not a production code change.
    try {
        Invoke-BenchSql -Sql 'ANALYZE agentx_knowledge_base, agentx_knowledge_document, agentx_knowledge_chunk, agentx_knowledge_chunk_index;' | Out-Null
        $postIngestionAnalyze = $true
    } catch {
        $postIngestionAnalyze = $false
        $errorCount += 1
        $invariantViolations += 1
    }
    $mainChunkRow = @(Invoke-BenchSql -Sql @"
SELECT
 (SELECT COUNT(*) FROM agentx_knowledge_chunk WHERE kb_id = '$mainKbId'),
 (SELECT COUNT(*) FROM agentx_knowledge_chunk WHERE kb_id = '$mainKbId' AND parent_chunk_id IS NULL),
 (SELECT COUNT(*) FROM agentx_knowledge_chunk WHERE kb_id = '$mainKbId' AND parent_chunk_id IS NOT NULL),
 (SELECT COUNT(*) FROM agentx_knowledge_chunk_index WHERE kb_id = '$mainKbId'),
 (SELECT COUNT(*) FROM agentx_knowledge_document WHERE kb_id = '$mainKbId')
"@)
    $totalChunks = 0; $parentChunks = 0; $indexedRows = 0; $documentRows = 0
    if ($mainChunkRow.Count -gt 0) {
        $p = $mainChunkRow[0] -split '\|'
        if ($p.Count -ge 5) {
            $totalChunks = [long]$p[0]; $parentChunks = [long]$p[1]
            $childCount = [long]$p[2]; $indexedRows = [long]$p[3]; $documentRows = [long]$p[4]
        }
    }
    $ingestionFailures = @(Invoke-BenchSql -Sql "SELECT COALESCE(error_code, 'none') || ':' || COUNT(*) FROM agentx_knowledge_document WHERE kb_id = '$mainKbId' AND status = 'FAILED' GROUP BY COALESCE(error_code, 'none')")
    $ingestionStats = [ordered]@{
        documentsUploaded      = $documentRows
        documentsReady         = $readyMain
        documentsFailed        = $failedMain
        failedErrorCodes       = @($ingestionFailures)
        parentChunks           = $parentChunks
        childChunks            = $childCount
        totalChunks            = $totalChunks
        searchableIndexRows    = $indexedRows
        childChunksPerDocument = if ($documentRows -gt 0) { [math]::Round($childCount / [double]$documentRows, 2) } else { $null }
        ingestionSeconds       = [math]::Round($ingestSeconds, 2)
        childChunksPerSecond   = if ($ingestSeconds -gt 0) { [math]::Round($childCount / $ingestSeconds, 2) } else { $null }
        ingestionComplete      = $ingestionComplete
    }

    $searchQueries = @(
        'ledger alpha beta gamma delta',
        'hybrid retrieval token vector',
        'corpus3 ledger search',
        'ledger token vector corpus',
        'alpha beta gamma delta token',
        'retrieval ledger hybrid corpus',
        'corpus7 ledger alpha',
        'token vector ledger alpha',
        'benchmark search ledger beta',
        'gamma delta token corpus'
    )
    $knowledgeHelper = Invoke-BenchHelper -Command knowledge -TimeoutMs 180000 -Payload @{
        bases            = @($script:baseA, $script:baseB)
        kbId             = $mainKbId
        cookie           = $adminCookieHeader
        csrf             = $adminCsrf
        queries          = $searchQueries
        count            = $KnowledgeQueryCount
        concurrency      = $KnowledgeConcurrency
        jcmd             = $jcmdPath
        pids             = @($serverProcA.Id, $serverProcB.Id)
        heapIntervalMs   = 200
        requestTimeoutMs = 60000
    }
    $searchCalls = @($knowledgeHelper.calls)
    $opsCount += $searchCalls.Count
    $searchFailures = @($searchCalls | Where-Object { $_.status -ne 200 }).Count
    $errorCount += $searchFailures
    $searchFailureStatuses = @{}
    foreach ($call in @($searchCalls | Where-Object { $_.status -ne 200 })) {
        $searchFailureStatuses[[string]$call.status] = 1 + [int]($searchFailureStatuses[[string]$call.status] ?? 0)
    }
    $hitCounts = @($searchCalls | Where-Object { $null -ne $_.hits } | ForEach-Object { [long]$_.hits })
    $searchLatencies = @($searchCalls | ForEach-Object { [double]$_.latencyMs })
    $heapPeakA = $null; $heapPeakB = $null
    foreach ($peak in @($knowledgeHelper.heapPeaks)) {
        if ([long]$peak.pid -eq [long]$serverProcA.Id) { $heapPeakA = [double]$peak.peakUsedKb }
        if ([long]$peak.pid -eq [long]$serverProcB.Id) { $heapPeakB = [double]$peak.peakUsedKb }
    }
    $heapPeakAMb = if ($null -ne $heapPeakA) { [math]::Round($heapPeakA / 1024.0, 1) } else { $null }
    $heapPeakBMb = if ($null -ne $heapPeakB) { [math]::Round($heapPeakB / 1024.0, 1) } else { $null }
    $heapPeakMaxMb = if ($null -ne $heapPeakAMb -or $null -ne $heapPeakBMb) {
        [math]::Max([double]($heapPeakAMb ?? 0), [double]($heapPeakBMb ?? 0))
    } else { $null }

    # ------------------------------------- deterministic tail-target recall probe
    # Chunk ids are content-derived hashes, so the rank of a planted target is
    # only known after ingestion. Select the highest-ranked target chunk for
    # each unique marker and keep only those beyond the jdbc maxCandidates
    # boundary (5000). The probe then queries the target marker through the
    # public search path and mirrors the candidate SQL to measure whether the
    # tail target can enter the candidate pool at all.
    $tailTargets = @()
    foreach ($marker in $tailMarkers) {
        $rankRows = @(Invoke-BenchSql -Sql @"
SELECT c.document_id || '|' || c.chunk_id || '|' || r.rn
FROM agentx_knowledge_chunk c
JOIN (
    SELECT i.chunk_id, ROW_NUMBER() OVER (ORDER BY i.chunk_id) AS rn
    FROM agentx_knowledge_chunk_index i
    WHERE i.kb_id = '$mainKbId'
) r ON r.chunk_id = c.chunk_id
WHERE c.kb_id = '$mainKbId' AND c.parent_chunk_id IS NOT NULL
  AND c.enabled = TRUE AND c.content LIKE '%$marker%'
ORDER BY r.rn DESC LIMIT 1
"@)
        if ($rankRows.Count -eq 0) { continue }
        $parts = ([string]$rankRows[0]) -split '\|'
        if ($parts.Count -lt 3) { continue }
        $rank = [long]$parts[2]
        if ($rank -le $defaultMaxCandidates) { continue }
        $tailTargets += [pscustomobject]@{
            marker             = $marker
            documentId         = [string]$parts[0]
            chunkId            = [string]$parts[1]
            rank               = $rank
            candidateRetrieved = $false
            hitRetrieved       = $false
        }
    }
    if ($tailTargets.Count -eq 0) {
        $errorCount += 1
        $invariantViolations += 1
    }
    $tailPublicFilter = Get-CandidateFilterSql -TenantId $tenant -WorkspaceId $workspace -KbId $mainKbId -EmbeddingModel $embeddingModel -Dimensions $embeddingDimensions -RolePredicate $publicRoles
    foreach ($target in $tailTargets) {
        $markerProbe = Invoke-BenchHelper -Command knowledge -TimeoutMs 60000 -Payload @{
            bases = @($script:baseA); kbId = $mainKbId; cookie = $adminCookieHeader; csrf = $adminCsrf
            queries = @($target.marker); count = 1; concurrency = 1; requestTimeoutMs = 30000
        }
        $opsCount += 1
        $markerCall = @($markerProbe.calls)[0]
        if ($null -eq $markerCall -or $markerCall.status -ne 200) {
            $errorCount += 1
        } elseif (@($markerCall.chunkIds) -contains $target.chunkId) {
            $target.hitRetrieved = $true
        }
        if ($IndexMode -eq 'pgvector') {
            $candidateSql = @"
SELECT COUNT(*) FROM (
    $candidateSelect
    $tailPublicFilter
      AND to_tsvector('simple', COALESCE(i.search_tokens, '')) @@ plainto_tsquery('simple', '$($target.marker)')
    ORDER BY ts_rank_cd(to_tsvector('simple', COALESCE(i.search_tokens, '')),
                        plainto_tsquery('simple', '$($target.marker)')) DESC, i.chunk_id
    LIMIT $defaultMaxCandidates
) q WHERE q.chunk_id = '$($target.chunkId)'
"@
        } else {
            $candidateSql = @"
SELECT COUNT(*) FROM (
    $candidateSelect
    $tailPublicFilter
    ORDER BY i.chunk_id LIMIT $defaultMaxCandidates
) q WHERE q.chunk_id = '$($target.chunkId)'
"@
        }
        $candidateCount = @(Invoke-BenchSql -Sql $candidateSql)
        $opsCount += 1
        if ($candidateCount.Count -gt 0 -and [long]$candidateCount[0] -ge 1) {
            $target.candidateRetrieved = $true
        }
    }
    $tailRecallRate = if ($tailTargets.Count -gt 0) {
        [math]::Round(@($tailTargets | Where-Object { $_.hitRetrieved }).Count / [double]$tailTargets.Count, 4)
    } else { 0.0 }
    $tailCandidateCoverage = if ($tailTargets.Count -gt 0) {
        [math]::Round(@($tailTargets | Where-Object { $_.candidateRetrieved }).Count / [double]$tailTargets.Count, 4)
    } else { 0.0 }
    $capacityCoverageRatio = if ($childCount -gt 0) {
        [math]::Round([math]::Min([double]$defaultMaxCandidates, [double]$childCount) / [double]$childCount, 4)
    } else { 0.0 }
    $candidateCoverageRatio = if ($IndexMode -eq 'pgvector') {
        $tailCandidateCoverage
    } else {
        $capacityCoverageRatio
    }
    $selectedTarget = if ($tailTargets.Count -gt 0) { $tailTargets[0] } else { $null }
    $pgVectorVersion = $null
    $pgVectorEmbeddingMatchesIndex = $null
    $pgVectorSyncOk = $true
    if ($IndexMode -eq 'pgvector') {
        $extRows = @(Invoke-BenchSql -Sql "SELECT extversion FROM pg_extension WHERE extname = 'vector'")
        $pgVectorVersion = if ($extRows.Count -gt 0) { [string]$extRows[0] } else { 'missing' }
        if ($pgVectorVersion -eq 'missing') {
            $errorCount += 1
            $invariantViolations += 1
        }
        $syncRows = @(Invoke-BenchSql -Sql "SELECT (SELECT COUNT(*) FROM agentx_knowledge_chunk_pgvector) || '|' || (SELECT COUNT(*) FROM agentx_knowledge_chunk_index)")
        if ($syncRows.Count -gt 0) {
            $syncParts = ([string]$syncRows[0]) -split '\|'
            if ($syncParts.Count -ge 2) {
                $pgVectorSyncOk = ([long]$syncParts[0] -eq [long]$syncParts[1])
            } else { $pgVectorSyncOk = $false }
        } else { $pgVectorSyncOk = $false }
        if (-not $pgVectorSyncOk) {
            $errorCount += 1
            $invariantViolations += 1
        }
        if ($null -ne $selectedTarget) {
            $embeddingRows = @(Invoke-BenchSql -Sql "SELECT embedding_json FROM agentx_knowledge_chunk_index WHERE chunk_id = '$($selectedTarget.chunkId)'")
            if ($embeddingRows.Count -gt 0) {
                $matchRows = @(Invoke-BenchSql -Sql @"
SELECT COUNT(*) FROM agentx_knowledge_chunk_pgvector
WHERE chunk_id = '$($selectedTarget.chunkId)'
  AND (embedding <=> '$([string]$embeddingRows[0])'::vector) < 0.000001
"@)
                $pgVectorEmbeddingMatchesIndex = ($matchRows.Count -gt 0 -and [long]$matchRows[0] -ge 1)
            } else { $pgVectorEmbeddingMatchesIndex = $false }
        }
    }
    $tailTargetsReport = @($tailTargets | ForEach-Object {
        [ordered]@{
            marker             = $_.marker
            documentId         = $_.documentId
            chunkId            = $_.chunkId
            rank               = $_.rank
            candidateRetrieved = $_.candidateRetrieved
            hitRetrieved       = $_.hitRetrieved
        }
    })
    $tailProbe = [ordered]@{
        enabled                        = $true
        indexMode                      = $IndexMode
        targetDocumentsPlanted         = $KnowledgeTailTargetDocuments
        searchableChildChunks          = $childCount
        selectionRule                  = "highest marker-matching chunk with chunk_id rank > $defaultMaxCandidates"
        tailTargetCount                = $tailTargets.Count
        tailTargetRecallRate           = $tailRecallRate
        tailTargetCandidateCoverage    = $tailCandidateCoverage
        candidateCoverageRatio         = $candidateCoverageRatio
        capacityCoverageRatio          = $capacityCoverageRatio
        selectedTargetDocumentId       = if ($null -ne $selectedTarget) { $selectedTarget.documentId } else { $null }
        selectedTargetChunkId          = if ($null -ne $selectedTarget) { $selectedTarget.chunkId } else { $null }
        selectedTargetRank             = if ($null -ne $selectedTarget) { $selectedTarget.rank } else { $null }
        pgVectorExtensionVersion       = $pgVectorVersion
        pgVectorEmbeddingMatchesIndex  = $pgVectorEmbeddingMatchesIndex
        pgVectorTableRowCountMatchesIndex = if ($IndexMode -eq 'pgvector') { $pgVectorSyncOk } else { $null }
        targets                        = $tailTargetsReport
    }

    # ------------------------------------------- unauthorized access probes
    $unauthorizedProbeCalls = 0
    $roleDisallowedStatus = $null; $roleDisallowedHits = 0
    $roleAllowedStatus = $null; $roleAllowedHits = 0
    $unknownKbStatus = $null; $unknownKbHits = 0

    $probeDisallowed = Invoke-BenchHelper -Command knowledge -TimeoutMs 60000 -Payload @{
        bases = @($script:baseA); kbId = $privateKbId; cookie = $adminCookieHeader; csrf = $adminCsrf
        queries = @('confidentialneedle'); count = 1; concurrency = 1; requestTimeoutMs = 30000
    }
    $unauthorizedProbeCalls += 1
    $opsCount += 1
    if (@($probeDisallowed.calls)[0].status -ne 200) { $errorCount += 1 }
    $roleDisallowedStatus = @($probeDisallowed.calls)[0].status
    $roleDisallowedHits = [long](@($probeDisallowed.calls)[0].hits ?? 0)
    $unauthorizedHits += $roleDisallowedHits

    $probeAllowed = Invoke-BenchHelper -Command knowledge -TimeoutMs 60000 -Payload @{
        bases = @($script:baseA); kbId = $privateKbId; cookie = $adminCookieHeader; csrf = $adminCsrf
        queries = @(@{ query = 'confidentialneedle'; roles = @('bench-reader') })
        count = 1; concurrency = 1; requestTimeoutMs = 30000
    }
    $unauthorizedProbeCalls += 1
    $opsCount += 1
    $allowedCall = @($probeAllowed.calls)[0]
    $roleAllowedStatus = $allowedCall.status
    $roleAllowedHits = [long]($allowedCall.hits ?? 0)
    if ($allowedCall.status -ne 200) { $errorCount += 1 }
    if ($roleAllowedHits -lt 1) { $errorCount += 1; $invariantViolations += 1 }

    $probeUnknown = Invoke-BenchHelper -Command knowledge -TimeoutMs 60000 -Payload @{
        bases = @($script:baseA); kbId = 'kb_missing_bench_probe'; cookie = $adminCookieHeader; csrf = $adminCsrf
        queries = @('confidentialneedle'); count = 1; concurrency = 1; requestTimeoutMs = 30000
    }
    $unauthorizedProbeCalls += 1
    $opsCount += 1
    $unknownCall = @($probeUnknown.calls)[0]
    $unknownKbStatus = $unknownCall.status
    $unknownKbHits = [long]($unknownCall.hits ?? 0)
    $unauthorizedHits += $unknownKbHits
    if ($unknownCall.status -ne 404 -and $unknownCall.status -ne 200) { $errorCount += 1 }
    if ($unknownCall.status -eq 200 -and $unknownKbHits -gt 0) { $errorCount += 1 }

    # direct SQL pre-filter isolation probes (same predicate as JdbcKnowledgeSearchIndex)
    $privateRolesAllowed = "b.allowed_roles_json = '[]' OR EXISTS (SELECT 1 FROM agentx_knowledge_base_role br WHERE br.tenant_id = b.tenant_id AND br.workspace_id = b.workspace_id AND br.kb_id = b.kb_id AND br.role IN ('bench-reader'))"
    $privateRolesDisallowed = "b.allowed_roles_json = '[]' OR EXISTS (SELECT 1 FROM agentx_knowledge_base_role br WHERE br.tenant_id = b.tenant_id AND br.workspace_id = b.workspace_id AND br.kb_id = b.kb_id AND br.role IN ('platform_admin'))"
    $sqlProbeWrongTenant = Get-CandidateCount -FilterSql (Get-CandidateFilterSql -TenantId 'tenant-other-bench' -WorkspaceId $workspace -KbId $mainKbId -EmbeddingModel $embeddingModel -Dimensions $embeddingDimensions -RolePredicate $publicRoles) -SelectSql $candidateSelect
    $sqlProbeDisallowed = Get-CandidateCount -FilterSql (Get-CandidateFilterSql -TenantId $tenant -WorkspaceId $workspace -KbId $privateKbId -EmbeddingModel $embeddingModel -Dimensions $embeddingDimensions -RolePredicate $privateRolesDisallowed) -SelectSql $candidateSelect
    $sqlProbeAllowed = Get-CandidateCount -FilterSql (Get-CandidateFilterSql -TenantId $tenant -WorkspaceId $workspace -KbId $privateKbId -EmbeddingModel $embeddingModel -Dimensions $embeddingDimensions -RolePredicate $privateRolesAllowed) -SelectSql $candidateSelect
    $opsCount += 3
    $unauthorizedHits += $sqlProbeWrongTenant + $sqlProbeDisallowed
    if ($sqlProbeAllowed -lt 1) { $errorCount += 1; $invariantViolations += 1 }
    $roleProbe = [ordered]@{
        defaultRoleDisallowedHttpStatus = $roleDisallowedStatus
        defaultRoleDisallowedHits       = $roleDisallowedHits
        allowedRoleHttpStatus           = $roleAllowedStatus
        allowedRoleHits                 = $roleAllowedHits
        unknownKbHttpStatus             = $unknownKbStatus
        unknownKbHits                   = $unknownKbHits
        sqlWrongTenantRows              = $sqlProbeWrongTenant
        sqlDisallowedRoleRows           = $sqlProbeDisallowed
        sqlAllowedRoleRows              = $sqlProbeAllowed
        probesRun                       = $unauthorizedProbeCalls + 3
    }

    # ------------------------------------- JDBC pre-filter capacity boundary
    $publicFilter = Get-CandidateFilterSql -TenantId $tenant -WorkspaceId $workspace -KbId $mainKbId -EmbeddingModel $embeddingModel -Dimensions $embeddingDimensions -RolePredicate $publicRoles
    $capacityLimits = @(1000, 5000, 10000, 20000)
    $capacityRows = @()
    foreach ($limit in $capacityLimits) {
        $samples = @()
        for ($repeat = 0; $repeat -lt 3; $repeat++) {
            $samples += Explain-CandidateQuery -SelectSql $candidateSelect -FilterSql $publicFilter -Limit $limit
        }
        $execValues = @($samples | ForEach-Object { [double]$_.executionMs } | Sort-Object)
        $planValues = @($samples | ForEach-Object { [double]$_.planningMs } | Sort-Object)
        $capacityRows += [ordered]@{
            limit                = $limit
            rowsReturned         = $samples[0].rows
            executionMsMedian    = [math]::Round([double]$execValues[1], 3)
            executionMsMin       = [math]::Round([double]$execValues[0], 3)
            executionMsMax       = [math]::Round([double]$execValues[2], 3)
            planningMsMedian     = [math]::Round([double]$planValues[1], 3)
        }
    }
    $opsCount += $capacityLimits.Count * 3
    $coverage = if ($childCount -gt 0) {
        [math]::Round([math]::Min([double]$defaultMaxCandidates, [double]$childCount) / [double]$childCount, 4)
    } else { $null }
    $capacity = [ordered]@{
        defaultMaxCandidates        = $defaultMaxCandidates
        searchableChildChunks       = $childCount
        candidateCoverageRatio      = $coverage
        candidateSqlOrdering        = 'ORDER BY i.chunk_id LIMIT maxCandidates (no relevance ordering)'
        sqlCandidateTimings         = $capacityRows
        boundaryNotes               = @(
            'All tenant/workspace/role/kb/status/enabled predicates are pushed into one SQL statement; isolation is enforced before BM25/vector/RRF scoring.',
            'The candidate query materializes content, parent content, embedding JSON (128 dimensions in this run) and term-count JSON for up to maxCandidates rows into JVM memory per query before scoring.',
            'With the default maxCandidates=5000 and more than 5000 searchable child chunks, only the first 5000 rows in chunk_id order enter scoring; chunk_id is a content-derived hash, so the retained subset is not relevance-ordered and recall truncates arbitrarily above the cap.',
            'Raising maxCandidates (allowed up to 20000) linearly increases per-query JDBC row mapping and heap pressure; the measured SQL timings show the cost curve at 1k, 5k, 10k and 20k limits.',
            'Capacity conclusion: pure JDBC pre-filter is suitable for small bounded candidate pools; at 10k+ searchable child chunks, per-query candidate materialization and recall truncation become the limiting factors, which is the objective basis for considering pgvector ANN / tsvector indexes next.'
        )
    }

    # -------------------------------------------------------------- reporting
    $knowledgePhase = [ordered]@{
        ingestion           = $ingestionStats
        indexMode           = $IndexMode
        embedding           = [ordered]@{ provider = 'contract'; model = $embeddingModel; dimensions = $embeddingDimensions }
        rerankEnabled       = $false
        searches            = [ordered]@{
            requests        = $searchCalls.Count
            http200         = @($searchCalls | Where-Object { $_.status -eq 200 }).Count
            failures        = $searchFailures
            failureHttpStatuses = $searchFailureStatuses
            zeroHitRequests = @($hitCounts | Where-Object { $_ -eq 0 }).Count
            hitCountMin     = if ($hitCounts.Count -gt 0) { ($hitCounts | Measure-Object -Minimum).Minimum } else { $null }
            hitCountMax     = if ($hitCounts.Count -gt 0) { ($hitCounts | Measure-Object -Maximum).Maximum } else { $null }
            hitCountMean    = if ($hitCounts.Count -gt 0) { [math]::Round(($hitCounts | Measure-Object -Average).Average, 2) } else { $null }
            latencyMs       = Get-Stats -Values $searchLatencies
            concurrency     = $KnowledgeConcurrency
        }
        heap                = [ordered]@{
            jvmMaxHeapMb          = 1024
            instanceAPeakUsedMb   = $heapPeakAMb
            instanceBPeakUsedMb   = $heapPeakBMb
            maxObservedUsedMb     = $heapPeakMaxMb
            sampling              = if ($jcmdPath) { 'jcmd GC.heap_info sampled during the search phase' } else { 'unavailable (jcmd not found)' }
        }
        tailTargetProbe     = $tailProbe
        roleIsolationProbes = $roleProbe
        preFilterCapacity   = $capacity
    }

    $gateErrorPassed = ($errorCount -eq 0)
    $gateDuplicatePassed = ($duplicateExecutions -eq 0)
    $gateUnauthorizedPassed = ($unauthorizedHits -eq 0)
    $gateTailRecallPassed = if ($IndexMode -eq 'pgvector') {
        $tailRecallRate -ge 1.0 -and $tailCandidateCoverage -ge 1.0
    } else { $true }
    $gateCoveragePassed = if ($IndexMode -eq 'pgvector') {
        $candidateCoverageRatio -ge 1.0
    } else { $true }
    $allGatesPassed = $gateErrorPassed -and $gateDuplicatePassed -and
        $gateUnauthorizedPassed -and $gateTailRecallPassed -and $gateCoveragePassed
    $errorRate = if ($opsCount -gt 0) {
        [math]::Round([math]::Min(1.0, $errorCount / [double]$opsCount), 6)
    } else { 0.0 }

    $gates = [ordered]@{
        errorRate = [ordered]@{
            value = $errorRate; threshold = 0; errorCount = $errorCount; operations = $opsCount; passed = $gateErrorPassed
        }
        duplicateExecutions = [ordered]@{
            value = $duplicateExecutions; threshold = 0; passed = $gateDuplicatePassed
        }
        unauthorizedHits = [ordered]@{
            value = $unauthorizedHits; threshold = 0; passed = $gateUnauthorizedPassed
        }
        tailTargetRecall = [ordered]@{
            value = $tailRecallRate; threshold = 1.0
            required = ($IndexMode -eq 'pgvector'); passed = $gateTailRecallPassed
        }
        candidateCoverage = [ordered]@{
            value = $candidateCoverageRatio; threshold = 1.0
            required = ($IndexMode -eq 'pgvector'); passed = $gateCoveragePassed
        }
    }
    $invariants = [ordered]@{
        dualWorkerObserved            = $dualWorkerObserved
        approvalDecisionEventsPerApprovalOk = $approvalDecisionEventsOk
        writeExecutionAtMostOnce      = ($writeExecutionDuplicateApprovals -eq 0)
        knowledgeChildChunksAtLeast10k = ($childCount -ge 10000)
        knowledgeTailTargetsFound     = ($tailTargets.Count -gt 0)
        ingestionComplete             = $ingestionComplete
        pgVectorTableRowCountMatchesIndex = if ($IndexMode -eq 'pgvector') { $pgVectorSyncOk } else { $null }
        pgVectorEmbeddingMatchesIndex = if ($IndexMode -eq 'pgvector') { $pgVectorEmbeddingMatchesIndex } else { $null }
        sseStreamsComplete            = ($sseStreamsComplete -eq $SseCount)
        invariantViolationCount       = $invariantViolations
    }
    $environment = [ordered]@{
        startedAtUtc      = $scriptStart.ToUniversalTime().ToString('o')
        finishedAtUtc     = (Get-Date).ToUniversalTime().ToString('o')
        runId             = $runId
        hostOs            = [System.Runtime.InteropServices.RuntimeInformation]::OSDescription
        powerShell        = $PSVersionTable.PSVersion.ToString()
        logicalProcessors = [Environment]::ProcessorCount
        java              = $javaVersion
        node              = $nodeVersion
        dockerServer      = $dockerVersion
        serverJar         = [ordered]@{ file = $jarItem.Name; sizeBytes = $jarItem.Length; sha256 = $jarSha256 }
        postgresImage     = $PostgresImage
        knowledgeIndexMode = $IndexMode
        postgresShmSize   = '1g'
    }
    $config = [ordered]@{
        runtime                          = 'contract'
        runtimeClass                     = 'ContractTestRuntime'
        embedding                        = 'ContractEmbeddingClient'
        postgresShmSize                  = '1g'
        embeddingModel                   = $embeddingModel
        embeddingDimensions              = $embeddingDimensions
        rerankEnabled                    = $false
        serverInstances                  = 2
        jvmOptions                       = '-Xms128m -Xmx1g -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError'
        workerConcurrencyPerInstance     = 4
        workerPollIntervalMs             = 20
        workerLeaseTtlMs                 = 15000
        approvalPollIntervalMs           = 100
        streamPollIntervalMs             = 100
        eventsPgNotifyEnabled            = $false
        knowledgeIngestionEnabled        = $true
        knowledgeIngestionBatchSize      = 4
        knowledgeIngestionPollIntervalMs = 50
        knowledgeIngestionWorkers        = 2
        knowledgeChunkConfig             = [ordered]@{ maxParentChars = 1200; maxChildChars = 350; overlapChars = 40; maxChunksPerDocument = 2000 }
        knowledgeIndexMode               = $IndexMode
        knowledgeIndexDimensions         = 128
        knowledgeIndexHnswM              = 16
        knowledgeIndexHnswEfConstruction = 64
        knowledgeIndexEfSearch           = 100
        knowledgeIndexIterativeScan      = $true
        knowledgeIndexMaxScanTuples      = 20000
        knowledgeIndexExactFallback      = $true
        knowledgeTailTargetDocuments     = $KnowledgeTailTargetDocuments
        postIngestionAnalyze             = $postIngestionAnalyze
        consoleAcceptanceEnabled         = $true
        secretHandling                   = 'synthetic per-run secrets generated in memory; never written to the report'
    }

    $report = [ordered]@{
        schemaVersion = 'ax-033/benchmark/1'
        generatedAtUtc = (Get-Date).ToUniversalTime().ToString('o')
        runId         = $runId
        environment   = $environment
        config        = $config
        phases        = [ordered]@{
            runConcurrencyAndLeases = $runPhase
            dualWorkerLeaseEvidence = $leaseEvidence
            sse                     = $ssePhase
            writeToolApprovals      = $approvalsPhase
            knowledgeHybridRetrieval = $knowledgePhase
        }
        gates         = $gates
        invariants    = $invariants
        notes         = @($notes)
        sanitization  = 'Report contains only aggregate metrics, synthetic configuration values and host/build metadata; no tokens, passwords, prompts, tool text or model output.'
    }

    $jsonText = $report | ConvertTo-Json -Depth 24

    $md = [System.Text.StringBuilder]::new()
    [void]$md.AppendLine('# AX-033 Load & Retrieval Benchmark')
    [void]$md.AppendLine('')
    [void]$md.AppendLine("- Run: ``$runId``")
    [void]$md.AppendLine("- Generated: $((Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))")
    [void]$md.AppendLine("- Result: **$(if ($allGatesPassed) { 'PASSED' } else { 'FAILED' })**")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## Hard gates')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Gate | Value | Threshold | Passed |')
    [void]$md.AppendLine('| --- | ---: | ---: | --- |')
    [void]$md.AppendLine("| errorRate | $errorRate ($errorCount/$opsCount) | 0 | $($gates.errorRate.passed) |")
    [void]$md.AppendLine("| duplicateExecutions | $duplicateExecutions | 0 | $($gates.duplicateExecutions.passed) |")
    [void]$md.AppendLine("| unauthorizedHits | $unauthorizedHits | 0 | $($gates.unauthorizedHits.passed) |")
    [void]$md.AppendLine("| tailTargetRecall (pgvector gate) | $tailRecallRate ($(if ($IndexMode -eq 'pgvector') { 'required' } else { 'jdbc baseline; not required' })) | 1 | $($gates.tailTargetRecall.passed) |")
    [void]$md.AppendLine("| candidateCoverage (pgvector gate) | $candidateCoverageRatio ($(if ($IndexMode -eq 'pgvector') { 'required' } else { 'jdbc baseline; not required' })) | 1 | $($gates.candidateCoverage.passed) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## Environment')
    [void]$md.AppendLine('')
    [void]$md.AppendLine("- Host OS: $($environment.hostOs); logical processors: $($environment.logicalProcessors)")
    [void]$md.AppendLine("- PowerShell: $($environment.powerShell); Java: $($environment.java); Node: $($environment.node); Docker server: $($environment.dockerServer)")
    [void]$md.AppendLine("- Server jar: $($environment.serverJar.file) ($([math]::Round($environment.serverJar.sizeBytes / 1MB, 1)) MB, SHA-256 ``$($environment.serverJar.sha256)``)")
    [void]$md.AppendLine("- PostgreSQL: $($environment.postgresImage) (disposable container, ``--shm-size=$($environment.postgresShmSize)``, ``pg_stat_statements`` preloaded)")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## Configuration (no secrets)')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('- Runtime: `agentx.runtime=contract` (`ContractTestRuntime`), embedding: `ContractEmbeddingClient` (128 dimensions), rerank: disabled; zero external model calls or fees')
    [void]$md.AppendLine("- Servers: 2 instances; JVM ``$($config.jvmOptions)``; worker concurrency 4 per instance, poll 20 ms, lease TTL 15 s")
    [void]$md.AppendLine('- SSE: default DB polling at 100 ms, `agentx.events.pg-notify.enabled=false`')
    [void]$md.AppendLine("- Knowledge: index mode ``$($config.knowledgeIndexMode)`` (dimensions 128; HNSW m 16, ef_construction 64, ef_search 100; iterative scan on, max_scan_tuples 20000, exact fallback on); ingestion enabled on both instances; batch 4, poll 50 ms; chunk config 1200/350/40 with max 2000 chunks per document")
    [void]$md.AppendLine("- Post-ingestion planner normalization: explicit ``ANALYZE`` of the knowledge tables before search measurement ($postIngestionAnalyze)")
    [void]$md.AppendLine('- Approval seeding: `agentx.console.acceptance.enabled=true` (acceptance-only)')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## 1. Run concurrency and dual-worker leases')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Metric | Value |')
    [void]$md.AppendLine('| --- | --- |')
    [void]$md.AppendLine("| Requested / completed / succeeded | $($runPhase.requestedRuns) / $($runPhase.completedRuns) / $($runPhase.succeededRuns) |")
    [void]$md.AppendLine("| Throughput (completed runs / enqueue-to-last-completion window) | $($runPhase.throughputRunsPerSec) runs/s |")
    [void]$md.AppendLine("| Enqueue latency | $(Format-Ms $runPhase.enqueueLatencyMs) |")
    [void]$md.AppendLine("| Queue + completion latency | $(Format-Ms $runPhase.queueCompletionLatencyMs) |")
    [void]$md.AppendLine("| Attempts distribution | $(($runPhase.attemptsDistribution.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ', ') |")
    [void]$md.AppendLine("| Duplicate executions | $($runPhase.duplicateExecutions) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('Dual-worker lease probe (8 `slow:` runs, sampled from `agentx_run.lease_owner`, then cancelled):')
    [void]$md.AppendLine('')
    [void]$md.AppendLine("| Metric | Value |")
    [void]$md.AppendLine('| --- | --- |')
    [void]$md.AppendLine("| Distinct lease owners observed | $($leaseEvidence.distinctWorkersObserved) |")
    [void]$md.AppendLine("| Max concurrent RUNNING runs | $($leaseEvidence.maxConcurrentRunningRuns) |")
    [void]$md.AppendLine("| Dual-worker observed | $($leaseEvidence.dualWorkerObserved) |")
    [void]$md.AppendLine("| Final probe statuses | $(($leaseEvidence.statusCounts.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ', ') |")
    [void]$md.AppendLine("| Duplicate executions (probe) | $($leaseEvidence.duplicateExecutions) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## 2. SSE first/terminal event latency and DB polling')
    [void]$md.AppendLine('')
    [void]$md.AppendLine("$SseCount concurrent ``slow:`` runs were streamed from the opposite instance. Latency is SSE client receipt time minus the persisted event's ``occurred_at`` in ``agentx_run_event``.")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Metric | Value |')
    [void]$md.AppendLine('| --- | --- |')
    [void]$md.AppendLine("| Streams requested / complete / errors | $($ssePhase.streamsRequested) / $($ssePhase.streamsComplete) / $($ssePhase.streamsWithErrors) |")
    [void]$md.AppendLine("| Events observed | $($ssePhase.eventsObserved) |")
    [void]$md.AppendLine("| First-event latency | $(Format-Ms $ssePhase.firstEventLatencyMs) |")
    [void]$md.AppendLine("| Terminal-event latency | $(Format-Ms $ssePhase.terminalEventLatencyMs) |")
    [void]$md.AppendLine("| Event-table SELECT calls during window | $($ssePhase.dbPolling.measuredEventSelectCalls) (measured: $($ssePhase.dbPolling.measured)) |")
    [void]$md.AppendLine("| Window | $($ssePhase.dbPolling.windowSeconds) s |")
    [void]$md.AppendLine("| Event-table polling QPS | $($ssePhase.dbPolling.eventTableSelectQps) (per stream: $($ssePhase.dbPolling.perStreamPollQps)) |")
    [void]$md.AppendLine("| Estimated QPS at 100 ms poll | $($ssePhase.dbPolling.estimatedQpsAtConfiguredInterval) |")
    [void]$md.AppendLine("| Duplicate executions | $($ssePhase.duplicateExecutions) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## 3. Write-tool approval concurrent decisions')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Metric | Value |')
    [void]$md.AppendLine('| --- | --- |')
    [void]$md.AppendLine("| Seeded approvals | $($approvalsPhase.seededApprovals) |")
    [void]$md.AppendLine("| Seed attempts / retries | $($approvalsPhase.seedAttempts) / $($approvalsPhase.seedRetries) |")
    [void]$md.AppendLine("| Decision requests | $($approvalsPhase.decisionRequests) |")
    [void]$md.AppendLine("| HTTP 200 / 409 / other | $($approvalsPhase.http200) / $($approvalsPhase.conflict409) / $($approvalsPhase.otherHttp) |")
    [void]$md.AppendLine("| Expected status pattern satisfied | $($approvalsPhase.expectedStatusPatternOk) |")
    [void]$md.AppendLine("| Final approval statuses | $(($approvalsPhase.finalApprovalStatuses.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ', ') |")
    [void]$md.AppendLine("| Approval-decision event invariant (1 per approval) | $($approvalsPhase.approvalDecisionEventInvariantOk) |")
    [void]$md.AppendLine("| Max write-execution rows per approval | $($approvalsPhase.writeExecutionsPerApprovalMax) |")
    [void]$md.AppendLine("| Write executions total | $($approvalsPhase.writeExecutionRowsTotal) |")
    [void]$md.AppendLine("| Write-execution at-most-once invariant | $($approvalsPhase.writeExecutionAtMostOnce) |")
    [void]$md.AppendLine("| Write ledger UNIQUE(approval_id) constraint present | $($approvalsPhase.writeExecutionLedgerUniqueApprovalConstraint) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('> The contract runtime never invokes write tools. This phase uses the existing acceptance-only PENDING approval seed and public `/v1` decision APIs; it validates concurrent decision serialization, 409 conflict handling and the unique-approval write ledger invariant, not an end-to-end HTTP write.')
    [void]$md.AppendLine('')
    [void]$md.AppendLine("## 4. 10,000+ child-chunk knowledge hybrid retrieval (indexMode=$IndexMode)")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Metric | Value |')
    [void]$md.AppendLine('| --- | --- |')
    [void]$md.AppendLine("| Index mode | **$IndexMode** (rag index: $(if ($IndexMode -eq 'pgvector') { 'agentx_knowledge_chunk_pgvector + GIN search_tokens' } else { 'jdbc full candidate scan' })) |")
    [void]$md.AppendLine("| Documents uploaded / READY / failed | $($ingestionStats.documentsUploaded) / $($ingestionStats.documentsReady) / $($ingestionStats.documentsFailed) |")
    [void]$md.AppendLine("| Parent chunks / child chunks / total | $($ingestionStats.parentChunks) / $($ingestionStats.childChunks) / $($ingestionStats.totalChunks) |")
    [void]$md.AppendLine("| Searchable index rows | $($ingestionStats.searchableIndexRows) |")
    [void]$md.AppendLine("| Ingestion time / child chunks per second | $($ingestionStats.ingestionSeconds) s / $($ingestionStats.childChunksPerSecond) |")
    [void]$md.AppendLine("| Search requests (HTTP 200 / failures / zero-hit) | $($knowledgePhase.searches.requests) / $($knowledgePhase.searches.http200) / $($knowledgePhase.searches.failures) / $($knowledgePhase.searches.zeroHitRequests) |")
    [void]$md.AppendLine("| Search failure HTTP statuses | $(($knowledgePhase.searches.failureHttpStatuses.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ', ') |")
    [void]$md.AppendLine("| Hits min / mean / max | $($knowledgePhase.searches.hitCountMin) / $($knowledgePhase.searches.hitCountMean) / $($knowledgePhase.searches.hitCountMax) |")
    [void]$md.AppendLine("| Search latency | $(Format-Ms $knowledgePhase.searches.latencyMs) |")
    [void]$md.AppendLine("| JVM max heap | $($knowledgePhase.heap.jvmMaxHeapMb) MB per instance |")
    [void]$md.AppendLine("| Observed heap peak instance A / B / max | $($knowledgePhase.heap.instanceAPeakUsedMb) / $($knowledgePhase.heap.instanceBPeakUsedMb) / $($knowledgePhase.heap.maxObservedUsedMb) MB |")
    [void]$md.AppendLine("| Heap sampling | $($knowledgePhase.heap.sampling) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('### Tail-target recall probe (deterministic)')
    [void]$md.AppendLine('')
    [void]$md.AppendLine("- Planted target documents: **$KnowledgeTailTargetDocuments** (unique lowercase marker token each; one searchable child chunk per target document)")
    [void]$md.AppendLine("- Selection rule: highest marker-matching chunk whose ``chunk_id`` rank is **> $defaultMaxCandidates** (the jdbc ``maxCandidates`` truncation boundary)")
    [void]$md.AppendLine("- Searchable child chunks: **$childCount**; tail targets selected: **$($tailProbe.tailTargetCount)**")
    [void]$md.AppendLine("- Tail-target recall rate: **$([math]::Round($tailRecallRate * 100, 1))%**; tail-target candidate coverage: **$([math]::Round($tailCandidateCoverage * 100, 1))%**")
    [void]$md.AppendLine("- Mode candidate coverage ratio: **$([math]::Round($candidateCoverageRatio * 100, 1))%** (jdbc = min(maxCandidates, chunks)/chunks capacity coverage; pgvector = tail-target candidate coverage); capacity coverage for reference: **$([math]::Round($capacityCoverageRatio * 100, 1))%**")
    if ($null -ne $selectedTarget) {
        [void]$md.AppendLine("- Selected tail target: chunk ``$($selectedTarget.chunkId)``, document ``$($selectedTarget.documentId)``, chunk_id rank **$($selectedTarget.rank)**")
    }
    if ($IndexMode -eq 'pgvector') {
        [void]$md.AppendLine("- pgvector checks: extension version ``$pgVectorVersion``; table row count matches index rows: **$pgVectorSyncOk**; selected target embedding row matches the index embedding: **$pgVectorEmbeddingMatchesIndex**")
    }
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Marker | Document | Chunk | chunk_id rank | In candidate pool | In search hits |')
    [void]$md.AppendLine('| --- | --- | --- | ---: | --- | --- |')
    foreach ($targetRow in $tailProbe.targets) {
        [void]$md.AppendLine("| $($targetRow.marker) | $($targetRow.documentId) | $($targetRow.chunkId) | $($targetRow.rank) | $($targetRow.candidateRetrieved) | $($targetRow.hitRetrieved) |")
    }
    [void]$md.AppendLine('')
    [void]$md.AppendLine('### Pre-filter role/tenant isolation probes')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Probe | Value |')
    [void]$md.AppendLine('| --- | --- |')
    [void]$md.AppendLine("| Admin default role querying role-restricted KB: HTTP / hits | $($roleProbe.defaultRoleDisallowedHttpStatus) / $($roleProbe.defaultRoleDisallowedHits) |")
    [void]$md.AppendLine("| Explicit allowed role querying role-restricted KB: HTTP / hits | $($roleProbe.allowedRoleHttpStatus) / $($roleProbe.allowedRoleHits) |")
    [void]$md.AppendLine("| Unknown KB id: HTTP / hits | $($roleProbe.unknownKbHttpStatus) / $($roleProbe.unknownKbHits) |")
    [void]$md.AppendLine("| SQL candidate rows: wrong tenant / disallowed role / allowed role | $($roleProbe.sqlWrongTenantRows) / $($roleProbe.sqlDisallowedRoleRows) / $($roleProbe.sqlAllowedRoleRows) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('### JDBC pre-filter capacity boundary')
    [void]$md.AppendLine('')
    [void]$md.AppendLine("Default ``maxCandidates`` is **$defaultMaxCandidates**; searchable child chunks: **$childCount**; candidate coverage: **$([math]::Round($coverage * 100, 1))%**.")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| SQL LIMIT | Rows returned | Execution ms (median of 3) | Min / max ms | Planning ms (median) |')
    [void]$md.AppendLine('| ---: | ---: | ---: | --- | ---: |')
    foreach ($row in $capacityRows) {
        [void]$md.AppendLine("| $($row.limit) | $($row.rowsReturned) | $($row.executionMsMedian) | $($row.executionMsMin) / $($row.executionMsMax) | $($row.planningMsMedian) |")
    }
    [void]$md.AppendLine('')
    foreach ($note in $capacity.boundaryNotes) {
        [void]$md.AppendLine("- $note")
    }
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## Invariants')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('| Invariant | Value |')
    [void]$md.AppendLine('| --- | --- |')
    [void]$md.AppendLine("| Dual-worker observed | $($invariants.dualWorkerObserved) |")
    [void]$md.AppendLine("| Approval decision events per approval OK | $($invariants.approvalDecisionEventsPerApprovalOk) |")
    [void]$md.AppendLine("| Write execution at most once | $($invariants.writeExecutionAtMostOnce) |")
    [void]$md.AppendLine("| Knowledge child chunks >= 10000 | $($invariants.knowledgeChildChunksAtLeast10k) |")
    [void]$md.AppendLine("| Knowledge tail targets found | $($invariants.knowledgeTailTargetsFound) |")
    [void]$md.AppendLine("| pgvector table row count matches index | $($invariants.pgVectorTableRowCountMatchesIndex) |")
    [void]$md.AppendLine("| pgvector selected target embedding row matches index | $($invariants.pgVectorEmbeddingMatchesIndex) |")
    [void]$md.AppendLine("| Ingestion complete | $($invariants.ingestionComplete) |")
    [void]$md.AppendLine("| SSE streams complete | $($invariants.sseStreamsComplete) |")
    [void]$md.AppendLine("| Invariant violations | $($invariants.invariantViolationCount) |")
    [void]$md.AppendLine('')
    [void]$md.AppendLine('## Notes and caveats')
    [void]$md.AppendLine('')
    [void]$md.AppendLine('- Synthetic corpus, deterministic contract runtime and contract embedding client; no external model calls or fees.')
    [void]$md.AppendLine('- Latency values are single-host baselines (including Docker Desktop networking/PostgreSQL on the same machine) and are not pass/fail thresholds. The hard gates are errorRate, duplicateExecutions and unauthorizedHits; pgvector mode additionally requires tail-target recall and candidate coverage to be 100%.')
    [void]$md.AppendLine('- The pure JDBC candidate query is capped by `maxCandidates` and ordered by `chunk_id`, not relevance; see the tail-target probe and capacity sections above for the recall/scale implication.')
    [void]$md.AppendLine('- In pgvector mode the candidate pool is the authorized union of vector Top-K (HNSW cosine) and lexical Top-K (GIN `search_tokens` / `plainto_tsquery`), still filtered by every security predicate in one SQL statement. The tail-target candidate probe mirrors the lexical route SQL for each unique marker, so it objectively shows whether a chunk beyond the jdbc truncation boundary can enter the candidate union.')
    [void]$md.AppendLine('- Without the explicit post-ingestion `ANALYZE`, auto-analyze may arrive after the first search wave; those first queries can then run with stale/missing planner statistics and show much higher latency and buffer-hit counts. The benchmark normalizes statistics so the measured baseline reflects steady-state retrieval, not post-bulk-load planner warm-up.')
    [void]$md.AppendLine('- Report sanitization: only aggregate metrics, synthetic configuration and host/build metadata are recorded; tokens, passwords, prompts, tool text and model output are excluded.')
    [void]$md.AppendLine('')
    $mdText = $md.ToString()

    # ---------------------------------------------------------- sanitize check
    $secretValues = @(
        $signingSecret, $adminKey, $dbPassword, $adminPassword, $approverPassword,
        $ownerToken, $approverToken, $adminCsrf, $approverCsrf,
        $adminCookieHeader, $approverCookieHeader
    )
    foreach ($secret in $secretValues) {
        if ([string]::IsNullOrEmpty($secret)) { continue }
        if ($jsonText.Contains($secret) -or $mdText.Contains($secret)) {
            throw 'Report sanitization check failed: secret material was detected in the report'
        }
    }
    if ($jsonText -match '(?i)bearer\s+[A-Za-z0-9_\-]{20,}') {
        throw 'Report sanitization check failed: bearer token shaped text was detected'
    }
    if ($jsonText.Contains($adminKey) -or $mdText.Contains($adminKey)) {
        throw 'Report sanitization check failed: admin key was detected in the report'
    }

    $jsonPath = Join-Path $runDir 'benchmark.json'
    $mdPath = Join-Path $runDir 'benchmark.md'
    Set-Content -LiteralPath $jsonPath -Value $jsonText -Encoding utf8 -NoNewline
    Set-Content -LiteralPath $mdPath -Value $mdText -Encoding utf8 -NoNewline
    Write-Host "Report: $mdPath"
    Write-Host "JSON:   $jsonPath"
    Write-Host ("Gates: errorRate={0} ({1}/{2}) duplicateExecutions={3} unauthorizedHits={4} tailRecall={5} candidateCoverage={6} -> {7}" -f `
        $errorRate, $errorCount, $opsCount, $duplicateExecutions, $unauthorizedHits, $tailRecallRate, $candidateCoverageRatio, $(if ($allGatesPassed) { 'PASSED' } else { 'FAILED' }))
    $script:benchmarkPassed = $allGatesPassed
} catch {
    $script:benchmarkPassed = $false
    Write-Host ("BENCHMARK FAILED: {0}" -f $_.Exception.Message) -ForegroundColor Red
} finally {
    if (-not $Keep) {
        foreach ($proc in @($serverProcA, $serverProcB)) {
            if ($null -ne $proc) {
                try {
                    if (-not $proc.HasExited) {
                        Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
                    }
                } catch { }
            }
        }
        if ($pgStarted -and $pgName) {
            try { & docker rm -f $pgName 2>$null | Out-Null } catch { }
        }
    } else {
        $kept = @()
        if ($null -ne $serverProcA) { $kept += "server-a pid=$($serverProcA.Id) port=$portA" }
        if ($null -ne $serverProcB) { $kept += "server-b pid=$($serverProcB.Id) port=$portB" }
        if ($pgStarted) { $kept += "postgres container=$pgName" }
        Write-Host ("-Keep supplied; left running: {0}" -f ($kept -join '; '))
    }
    foreach ($name in $envNames) {
        [System.Environment]::SetEnvironmentVariable($name, $originalEnv[$name])
    }
}

if (-not $script:benchmarkPassed) {
    exit 1
}
exit 0
