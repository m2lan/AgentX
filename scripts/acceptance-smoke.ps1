<#
.SYNOPSIS
Runs one real HTTP acceptance turn against an already-started AgentX server.

.DESCRIPTION
Issues a short-lived embed token with the admin key, creates an owned session,
starts a run, waits for its terminal state and prints the public event summary.
Use this after starting the server with the real AgentScope model, MCP and/or
business connector configuration. The script never prints embed/admin tokens
or tool arguments/results.

.EXAMPLE
./scripts/acceptance-smoke.ps1 -BaseUrl http://127.0.0.1:8080 `
  -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY `
  -Message "Reply with exactly: agentx-ok" -ExpectedReply "agentx-ok"
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [Parameter(Mandatory = $true)][string]$AdminKey,
    [string]$TenantId = 'acceptance-tenant',
    [string]$WorkspaceId = 'acceptance-workspace',
    [string]$ExternalUserId = 'acceptance-user',
    [string]$AgentId = 'acceptance-agent',
    [string]$Message = 'Reply with exactly: agentx-ok',
    [string]$ExpectedReply = '',
    [switch]$RequireToolEvents,
    [int]$TimeoutSeconds = 120,
    [int]$TtlSeconds = 300
)

$ErrorActionPreference = 'Stop'
$base = $BaseUrl.TrimEnd('/')
$JsonDepth = 10

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [hashtable]$Headers = @{},
        [object]$Body = $null
    )
    $request = @{
        Method      = $Method
        Uri         = "$base$Path"
        Headers     = $Headers
        ErrorAction = 'Stop'
    }
    if ($null -ne $Body) {
        $request.ContentType = 'application/json'
        $request.Body = ($Body | ConvertTo-Json -Depth $JsonDepth -Compress)
    }
    Invoke-RestMethod @request
}

function Get-Run {
    param([hashtable]$Headers, [string]$RunId)
    Invoke-Api -Method 'GET' -Path "/v1/runs/$RunId" -Headers $Headers
}

$token = Invoke-Api -Method 'POST' -Path '/v1/embed-tokens' -Headers @{
    'X-AgentX-Admin-Key' = $AdminKey
} -Body @{
    tenantId       = $TenantId
    workspaceId    = $WorkspaceId
    externalUserId = $ExternalUserId
    agentId        = $AgentId
    ttlSeconds     = $TtlSeconds
}
if (-not $token.token) {
    throw 'The embed-token response did not contain a token.'
}
$auth = @{ Authorization = "Bearer $($token.token)" }

$session = Invoke-Api -Method 'POST' -Path '/v1/sessions' -Headers $auth -Body @{
    title = 'acceptance smoke'
}
$idempotencyKey = "acceptance-$([guid]::NewGuid().ToString('N'))"
$started = Invoke-Api -Method 'POST' -Path "/v1/sessions/$($session.sessionId)/runs" -Headers @{
    Authorization  = $auth.Authorization
    'Idempotency-Key' = $idempotencyKey
} -Body @{
    message = $Message
}
$runId = $started.runId
Write-Host "started run=$runId status=$($started.status)"

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$run = $started
while ($run.status -notin @('succeeded', 'failed', 'cancelled')) {
    if ((Get-Date) -ge $deadline) {
        throw "Run $runId did not reach a terminal state within $TimeoutSeconds seconds (status=$($run.status))."
    }
    Start-Sleep -Milliseconds 500
    $run = Get-Run -Headers $auth -RunId $runId
}

$events = @(Invoke-Api -Method 'GET' -Path "/v1/runs/$runId/events" -Headers $auth)
# Invoke-RestMethod may hand a JSON array back as one nested object when it is
# returned through a helper function; normalize before grouping event types.
while ($events.Count -eq 1 -and $events[0] -is [System.Array]) {
    $events = @($events[0])
}
$toolEvents = @($events | Where-Object { $_.type -like 'tool.call.*' })
$eventCounts = $events | Group-Object type | Sort-Object Name |
    ForEach-Object { "$($_.Name)=$($_.Count)" }

Write-Host "terminal status=$($run.status) completedAt=$($run.completedAt)"
Write-Host "events: $($eventCounts -join ', ')"
Write-Host "tool lifecycle events=$($toolEvents.Count)"
if ($run.reply) {
    Write-Host "reply: $($run.reply)"
}
if ($run.status -ne 'succeeded') {
    throw "Acceptance run did not succeed: status=$($run.status) error=$($run.error)"
}
if ([string]::IsNullOrWhiteSpace($run.reply)) {
    throw 'Acceptance run succeeded but the reply is empty.'
}
if ($ExpectedReply -ne '' -and $run.reply.Trim() -ne $ExpectedReply.Trim()) {
    throw "Reply did not match ExpectedReply. Expected '$ExpectedReply' but got '$($run.reply)'."
}
if ($RequireToolEvents -and $toolEvents.Count -eq 0) {
    throw 'No tool.call.* event was recorded for this run; configure a tool and prompt the model to use it.'
}
Write-Host 'ACCEPTANCE SMOKE PASSED'
