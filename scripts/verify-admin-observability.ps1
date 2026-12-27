param(
    [Parameter(Mandatory = $true)]
    [string]$ServerJar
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

Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::OpenRead($jarPath)
try {
    $entry = $archive.Entries | Where-Object { $_.FullName -eq 'META-INF/MANIFEST.MF' } | Select-Object -First 1
    if (-not $entry) { throw 'server jar has no META-INF/MANIFEST.MF' }
    $reader = New-Object System.IO.StreamReader($entry.Open())
    try { $manifest = $reader.ReadToEnd() } finally { $reader.Close() }
} finally {
    $archive.Dispose()
}
$versionMatch = [regex]::Match($manifest, '(?m)^Implementation-Version: (.+?)\r?$')
if (-not $versionMatch.Success) { throw 'server jar manifest has no Implementation-Version' }
$expectedVersion = $versionMatch.Groups[1].Value.Trim()

$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$listener.Start()
$port = ([System.Net.IPEndPoint]$listener.LocalEndpoint).Port
$listener.Stop()

$adminKey = [Convert]::ToBase64String(
    [System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$signingSecret = [Convert]::ToBase64String(
    [System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$db = Join-Path $repoRoot ('target\admin-observability-' + [guid]::NewGuid().ToString('N') + '.sqlite')
$stdoutLog = Join-Path $repoRoot 'target\admin-observability-acceptance.out.log'
$stderrLog = Join-Path $repoRoot 'target\admin-observability-acceptance.err.log'
Remove-Item -LiteralPath $stdoutLog, $stderrLog -Force -ErrorAction SilentlyContinue

$env:AGENTX_RUNTIME = 'echo'
$env:AGENTX_PORT = "$port"
$env:AGENTX_SIGNING_SECRET = $signingSecret
$env:AGENTX_ADMIN_KEY = $adminKey
$env:AGENTX_WORKER_POLL_INTERVAL_MS = '20'
$env:AGENTX_DB_URL = 'jdbc:sqlite:' + ($db -replace '\\', '/')
$env:AGENTX_BASE_URL = "http://127.0.0.1:$port"

$server = Start-Process -FilePath 'java' -ArgumentList @('-jar', $jarPath) `
    -WorkingDirectory $repoRoot -RedirectStandardOutput $stdoutLog `
    -RedirectStandardError $stderrLog -PassThru -WindowStyle Hidden

$baseUrl = "http://127.0.0.1:$port"
$headers = @{ 'X-AgentX-Admin-Key' = $adminKey }
$health = $null
try {
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline) {
        try {
            $health = Invoke-RestMethod -Uri "$baseUrl/v1/admin/health" -Headers $headers -TimeoutSec 2
            break
        } catch {
            Start-Sleep -Milliseconds 250
        }
    }
    if ($null -eq $health) { throw 'admin health endpoint did not become ready' }
    if ($health.databaseReachable -ne $true) { throw 'admin health did not report databaseReachable=true' }

    $info = Invoke-RestMethod -Uri "$baseUrl/v1/admin/info" -Headers $headers -TimeoutSec 5
    if ($info.version -ne $expectedVersion) {
        throw "admin info version did not match jar manifest ($expectedVersion)"
    }
    if ($info.uptimeSeconds -lt 0) { throw 'admin info returned negative uptime' }
    if (-not $info.startedAt -or -not $info.checkedAt) { throw 'admin info missing timestamps' }

    $promResponse = Invoke-WebRequest -Uri "$baseUrl/v1/admin/metrics/prometheus" `
        -Headers $headers -TimeoutSec 10
    $prometheus = $promResponse.Content
    $promContentType = [string]($promResponse.Headers['Content-Type'] -join ',')
    if (-not $promContentType.StartsWith('text/plain')) {
        throw 'prometheus response did not use a text/plain content type'
    }
    $promCacheControl = [string]($promResponse.Headers['Cache-Control'] -join ',')
    if ($promCacheControl -notmatch 'no-store') {
        throw 'prometheus response did not set Cache-Control: no-store'
    }
    if (-not $prometheus.Contains("agentx_app_info{version=`"$expectedVersion`"} 1")) {
        throw 'prometheus response did not contain the jar manifest app version'
    }
    $uptimeMatch = [regex]::Match($prometheus, '(?m)^agentx_app_uptime_seconds (\d+)$')
    if (-not $uptimeMatch.Success -or [long]$uptimeMatch.Groups[1].Value -lt 0) {
        throw 'prometheus response did not contain a non-negative app uptime'
    }
    $startedMatch = [regex]::Match(
        $prometheus, '(?m)^agentx_app_started_timestamp_seconds (\d+\.\d{3})$')
    if (-not $startedMatch.Success) {
        throw 'prometheus response did not contain the app start timestamp'
    }
    $heapUsedMatch = [regex]::Match($prometheus,
        '(?m)^agentx_jvm_heap_used_bytes (\d+)$')
    if (-not $heapUsedMatch.Success) {
        throw 'prometheus response did not contain a non-negative JVM heap used gauge'
    }
    $heapMaxMatch = [regex]::Match($prometheus,
        '(?m)^agentx_jvm_heap_max_bytes ([1-9]\d*)$')
    if (-not $heapMaxMatch.Success) {
        throw 'prometheus response did not contain a positive JVM heap max gauge'
    }
    $threadsLiveMatch = [regex]::Match($prometheus,
        '(?m)^agentx_jvm_threads_live ([1-9]\d*)$')
    if (-not $threadsLiveMatch.Success) {
        throw 'prometheus response did not contain a positive live-thread gauge'
    }
    $threadsPeakMatch = [regex]::Match($prometheus,
        '(?m)^agentx_jvm_threads_peak ([1-9]\d*)$')
    if (-not $threadsPeakMatch.Success) {
        throw 'prometheus response did not contain a positive peak-thread gauge'
    }
    $classesLoadedMatch = [regex]::Match($prometheus,
        '(?m)^agentx_jvm_classes_loaded ([1-9]\d*)$')
    if (-not $classesLoadedMatch.Success) {
        throw 'prometheus response did not contain a positive loaded-classes gauge'
    }
    $gcCollectionsMatch = [regex]::Match($prometheus,
        '(?m)^agentx_jvm_gc_collections_total \d+$')
    if (-not $gcCollectionsMatch.Success) {
        throw 'prometheus response did not contain a non-negative GC collections counter'
    }
    $gcSecondsMatch = [regex]::Match($prometheus,
        '(?m)^agentx_jvm_gc_collection_seconds_total \d+\.\d{3}$')
    if (-not $gcSecondsMatch.Success) {
        throw 'prometheus response did not contain a three-decimal GC seconds counter'
    }

    $auditListResponse = Invoke-WebRequest -Uri "$baseUrl/v1/admin/audit/tool-calls" `
        -Headers $headers -TimeoutSec 10
    if ($auditListResponse.Content.Trim() -ne '[]') {
        throw 'admin audit list was not the expected empty array'
    }
    $auditFrom = (Get-Date).ToUniversalTime().AddHours(-1).ToString('yyyy-MM-ddTHH:mm:ssZ')
    $auditTo = (Get-Date).ToUniversalTime().AddHours(1).ToString('yyyy-MM-ddTHH:mm:ssZ')
    $auditRange = 'from=' + [uri]::EscapeDataString($auditFrom) +
        '&to=' + [uri]::EscapeDataString($auditTo)
    $auditSummary = Invoke-RestMethod -Uri `
        "$baseUrl/v1/admin/audit/tool-calls/summary?$auditRange" `
        -Headers $headers -TimeoutSec 10
    if ($auditSummary.totalEvents -ne 0) {
        throw 'admin audit summary was not empty on a fresh database'
    }
    $auditCsv = Invoke-WebRequest -Uri `
        "$baseUrl/v1/admin/audit/tool-calls/export?format=csv&$auditRange" `
        -Headers $headers -TimeoutSec 10
    $auditCsvHeader = 'runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt'
    if (-not (([string]($auditCsv.Headers['Content-Type'] -join ',')).StartsWith('text/csv') -and
            $auditCsv.Content.TrimStart().StartsWith($auditCsvHeader))) {
        throw 'admin audit export did not return the safe CSV header'
    }
    $auditTimeline = Invoke-RestMethod -Uri `
        "$baseUrl/v1/admin/audit/tool-calls/timeline?bucket=hour&$auditRange" `
        -Headers $headers -TimeoutSec 10
    if ($auditTimeline.bucket -ne 'hour' -or
        @($auditTimeline.buckets).Count -ne 0 -or
        -not $auditTimeline.from -or -not $auditTimeline.to) {
        throw 'admin audit timeline was not an empty hour bucket response'
    }
    $invalidTimelineStatus = 0
    try {
        Invoke-WebRequest -Uri `
            "$baseUrl/v1/admin/audit/tool-calls/timeline?bucket=minute&$auditRange" `
            -Headers $headers -TimeoutSec 5 | Out-Null
    } catch {
        $invalidTimelineStatus = [int]$_.Exception.Response.StatusCode
    }
    if ($invalidTimelineStatus -ne 400) {
        throw 'admin audit timeline did not reject an invalid bucket with 400'
    }

    $unauthorized = 0
    try {
        Invoke-WebRequest -Uri "$baseUrl/v1/admin/health" -TimeoutSec 5 | Out-Null
    } catch {
        $unauthorized = [int]$_.Exception.Response.StatusCode
    }
    if ($unauthorized -ne 401) { throw 'admin health did not require the admin key' }

    Write-Output 'ADMIN OBSERVABILITY ACCEPTANCE PASSED'
    Write-Output "version=$expectedVersion"
    Write-Output "databaseReachable=$($health.databaseReachable)"
    Write-Output "prometheusAppInfo=true"
    Write-Output "prometheusUptimeSeconds=$($uptimeMatch.Groups[1].Value)"
    Write-Output "prometheusJvmHeap=true"
    Write-Output "prometheusJvmThreads=true"
    Write-Output "prometheusJvmClasses=true"
    Write-Output "prometheusJvmGc=true"
    Write-Output 'prometheusCacheControl=no-store'
    Write-Output 'adminAuditListed=true'
    Write-Output 'adminAuditSummarized=true'
    Write-Output 'adminAuditExported=true'
    Write-Output 'adminAuditTimeline=true'
    Write-Output 'adminAuditTimelineInvalidRejected=true'
} finally {
    if ($server -and -not $server.HasExited) {
        Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue
        try { $server.WaitForExit(5000) | Out-Null } catch { }
    }
    foreach ($file in @($db, "$db-shm", "$db-wal")) {
        Remove-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue
    }
}
