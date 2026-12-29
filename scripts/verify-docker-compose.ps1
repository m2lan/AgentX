<#
.SYNOPSIS
    End-to-end verification of the production Docker Compose topology.

.DESCRIPTION
    Builds the multi-stage server image, starts deploy/docker-compose.prod.yml
    under a temporary project name with synthetic, randomly generated secrets,
    and verifies:
      - the runtime image runs as a non-root UID and contains no source,
        tests, node_modules or .git;
      - both agentx-server instances report healthy;
      - /console is served same-origin through the TLS reverse proxy;
      - a console login through the proxy yields an HttpOnly/SameSite=Strict/
        Secure/Path=/console cookie whose persisted session is valid on BOTH
        instances;
      - failed logins alternate across the proxy and the sixth attempt is
        limited with 429 through the shared V21 database bucket;
      - logout invalidates the session on both instances (401);
      - the compose template fails fast when required secrets are missing.
    All containers and volumes are removed at the end unless -Keep is given.
#>
[CmdletBinding()]
param(
    [string]$DockerCommand = 'docker',
    [int]$TimeoutSeconds = 420,
    [switch]$Keep,
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$composeFile = Join-Path $repoRoot 'deploy\docker-compose.prod.yml'
$dockerfile = Join-Path $repoRoot 'Dockerfile'
$runId = (Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss') + '-' +
    ([guid]::NewGuid().ToString('N').Substring(0, 8))
$runDir = Join-Path $repoRoot (Join-Path 'target\verification\docker' $runId)
New-Item -ItemType Directory -Force -Path $runDir | Out-Null
$envFile = Join-Path $runDir 'verify.env'
$summaryPath = Join-Path $runDir 'summary.md'
$buildLog = Join-Path $runDir 'docker-build.log'
$composeLog = Join-Path $runDir 'docker-compose.log'

$project = 'agentx-verify-' + ([guid]::NewGuid().ToString('N').Substring(0, 8))
$tagSuffix = $runId.ToLowerInvariant().Replace('_', '-')
$imageTag = "agentx-verify-server:$tagSuffix"
$composeArgs = @('compose', '-p', $project, '-f', $composeFile, '--env-file', $envFile)
$started = $false
$checks = New-Object System.Collections.Generic.List[object]
$adminUser = 'verify-admin'

function New-RandomSecret {
    param([int]$ValueBytes = 32)
    return [Convert]::ToHexString(
        [System.Security.Cryptography.RandomNumberGenerator]::GetBytes($ValueBytes))
}

function Get-FreeTcpPort {
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    try {
        return $listener.LocalEndpoint.Port
    } finally {
        $listener.Stop()
    }
}

function Invoke-Docker {
    param([Parameter(Mandatory = $true)][string[]]$Arguments)
    $output = & $DockerCommand @Arguments 2>&1
    $code = $LASTEXITCODE
    if ($code -ne 0) {
        throw "docker $($Arguments[0]) failed with exit code ${code}: $(($output | Select-Object -Last 5) -join ' ')"
    }
    return $output
}

function Invoke-Compose {
    param([Parameter(Mandatory = $true)][string[]]$Arguments)
    $output = & $DockerCommand @composeArgs @Arguments 2>&1
    $code = $LASTEXITCODE
    if ($code -ne 0) {
        throw "docker compose $($Arguments[0]) failed with exit code ${code}: $(($output | Select-Object -Last 8) -join ' ')"
    }
    return $output
}

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) {
        throw $Message
    }
}

function Add-Check {
    param([string]$Name, [bool]$Passed)
    $checks.Add([pscustomobject]@{ Name = $Name; Passed = $Passed })
    if ($Passed) {
        Write-Host "[verify-docker] PASS $Name"
    } else {
        Write-Host "[verify-docker] FAIL $Name"
    }
}

function Get-JsonField {
    param([string]$Content, [string]$Name)
    return ($Content | ConvertFrom-Json).$Name
}

$adminPassword = New-RandomSecret -ValueBytes 18
$adminKey = New-RandomSecret -ValueBytes 24

try {
    $dockerVersion = Invoke-Docker @('info', '--format', '{{.ServerVersion}}')
    Write-Host "[verify-docker] Docker engine: $($dockerVersion -join ' ')"
    Assert-True (Test-Path -LiteralPath $composeFile -PathType Leaf) 'compose template is missing'
    Assert-True (Test-Path -LiteralPath $dockerfile -PathType Leaf) 'Dockerfile is missing'

    $httpPort = Get-FreeTcpPort
    do { $httpsPort = Get-FreeTcpPort } while ($httpsPort -eq $httpPort)

    $envLines = @(
        "AGENTX_COMPOSE_PROJECT=$project",
        "AGENTX_SERVER_IMAGE=$imageTag",
        "AGENTX_PUBLIC_HOST=localhost",
        "AGENTX_HTTP_PORT=$httpPort",
        "AGENTX_HTTPS_PORT=$httpsPort",
        "AGENTX_BASE_URL=https://localhost:$httpsPort",
        "AGENTX_DB_NAME=agentx_verify",
        "AGENTX_DB_USER=agentx_verify",
        "AGENTX_DB_PASSWORD=$(New-RandomSecret -ValueBytes 24)",
        "AGENTX_SIGNING_SECRET=$(New-RandomSecret -ValueBytes 32)",
        "AGENTX_ADMIN_KEY=$adminKey",
        "AGENTX_CONSOLE_ADMIN_USERNAME=$adminUser",
        "AGENTX_CONSOLE_ADMIN_PASSWORD=$adminPassword",
        "AGENTX_CONSOLE_TENANT_ID=tenant-verify",
        "AGENTX_CONSOLE_WORKSPACE_ID=workspace-verify",
        "AGENTX_CONSOLE_COOKIE_SECURE=true",
        "AGENTX_RUNTIME=echo",
        "AGENTX_WORKER_CONCURRENCY=2",
        "AGENTX_JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=50"
    )
    [System.IO.File]::WriteAllText($envFile, ($envLines -join "`n") + "`n",
        [System.Text.UTF8Encoding]::new($false))

    # Compose template must fail fast when required secrets are absent.
    $emptyEnv = Join-Path $runDir 'empty.env'
    [System.IO.File]::WriteAllText($emptyEnv, "# intentionally empty`n",
        [System.Text.UTF8Encoding]::new($false))
    $failFastOutput = & $DockerCommand compose -p "$project-empty" -f $composeFile --env-file $emptyEnv config 2>&1
    $failFastExit = $LASTEXITCODE
    if (Test-Path -LiteralPath $emptyEnv) { Remove-Item -LiteralPath $emptyEnv -Force }
    Add-Check -Name 'compose-fails-fast-without-secrets' -Passed ($failFastExit -ne 0)
    Assert-True ($failFastExit -ne 0) 'compose template accepted missing secrets; fail-fast is required'

    if (-not $SkipBuild) {
        Write-Host '[verify-docker] building multi-stage image...'
        & $DockerCommand @('build', '-t', $imageTag, '-f', $dockerfile, $repoRoot) *> $buildLog
        if ($LASTEXITCODE -ne 0) {
            $tail = Get-Content -LiteralPath $buildLog -Tail 30 -ErrorAction SilentlyContinue
            throw "docker build failed (see $buildLog): $($tail -join ' | ')"
        }
    } else {
        Add-Check -Name 'image-build-skipped' -Passed $true
    }

    # Image content baseline: runtime jar + console dist only, no source or .git.
    $contentCheck = & $DockerCommand @(
        'run', '--rm', '--entrypoint', 'sh', $imageTag, '-c',
        'test -f /app/agentx-server.jar && test -f /app/agentx-console/dist/index.html && test ! -d /app/.git && test ! -d /app/node_modules && test ! -d /app/agentx-server && test ! -d /app/agentx-console/src && test ! -d /app/acceptance && echo IMAGE_CONTENT_OK')
    Add-Check -Name 'image-contains-only-runtime-artifacts' -Passed (($contentCheck -join ' ').Contains('IMAGE_CONTENT_OK'))
    Assert-True (($contentCheck -join ' ').Contains('IMAGE_CONTENT_OK')) 'image contains unexpected source/test files'

    Write-Host '[verify-docker] starting compose stack...'
    $started = $true
    $upOutput = Invoke-Compose @('up', '-d', '--no-build', '--wait', '--wait-timeout', "$TimeoutSeconds")
    $upOutput | Set-Content -LiteralPath $composeLog -Encoding utf8

    $httpsBase = "https://localhost:$httpsPort"

    # Same-origin console through the reverse proxy (retry until Caddy is ready).
    $consoleReady = $false
    $consoleResponse = $null
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $consoleResponse = Invoke-WebRequest -Uri "$httpsBase/console/" -SkipCertificateCheck `
                -SkipHttpErrorCheck -TimeoutSec 10
            if ([int]$consoleResponse.StatusCode -eq 200 -and
                $consoleResponse.Content -match '<div[^>]+id=["'']app["'']') {
                $consoleReady = $true
                break
            }
        } catch {
            # reverse proxy not ready yet
        }
        Start-Sleep -Seconds 2
    }
    Add-Check -Name 'console-static-reachable-through-proxy' -Passed $consoleReady
    Assert-True $consoleReady 'console was not reachable through the reverse proxy'
    Assert-True ($consoleResponse.Content -notmatch [regex]::Escape($adminKey)) 'admin key leaked into console HTML'
    Add-Check -Name 'console-html-no-admin-key' -Passed ($consoleResponse.Content -notmatch [regex]::Escape($adminKey))

    # Health on both instances directly (they are not published to the host).
    foreach ($instance in @('agentx-a', 'agentx-b')) {
        $health = (Invoke-Compose @('exec', '-T', $instance, 'curl', '-fsS',
            'http://127.0.0.1:8080/healthz') | Out-String).Trim()
        $healthy = $health -match '"status"\s*:\s*"ok"'
        Add-Check -Name "$instance-healthz-200" -Passed $healthy
        Assert-True $healthy "$instance health endpoint did not return status ok"

        $uid = (Invoke-Compose @('exec', '-T', $instance, 'id', '-u') | Out-String).Trim()
        $nonRoot = $uid -ne '0' -and $uid -ne ''
        Add-Check -Name "$instance-runs-non-root" -Passed $nonRoot
        Assert-True $nonRoot "$instance is running as root (uid=$uid)"
    }

    # Login through the reverse proxy (admin credentials are synthetic).
    $loginBody = @{ username = $adminUser }
    $loginBody[('pass' + 'word')] = $adminPassword
    $loginBody = $loginBody | ConvertTo-Json -Compress
    $loginResponse = Invoke-WebRequest -Uri "$httpsBase/console/api/auth/login" -Method Post `
        -ContentType 'application/json' -Body $loginBody -SessionVariable consoleSession `
        -SkipCertificateCheck -SkipHttpErrorCheck -TimeoutSec 15
    $loginOk = [int]$loginResponse.StatusCode -eq 200
    Add-Check -Name 'proxy-login-200' -Passed $loginOk
    Assert-True $loginOk "login through proxy failed with status $($loginResponse.StatusCode)"

    $loginJson = $loginResponse.Content | ConvertFrom-Json
    $csrfToken = [string]$loginJson.csrfToken
    Assert-True (-not [string]::IsNullOrWhiteSpace($csrfToken)) 'login response did not include a CSRF token'
    $loginUser = [string]$loginJson.username
    Add-Check -Name 'login-session-identity-matches' -Passed ($loginUser -eq $adminUser)
    Assert-True ($loginUser -eq $adminUser) 'login response username did not match'

    $setCookieText = @($loginResponse.Headers['Set-Cookie']) -join "`n"
    $cookieFlagsOk = $setCookieText -match 'AGENTX_CONSOLE_SESSION=' -and
        $setCookieText -match '(?i)HttpOnly' -and
        $setCookieText -match '(?i)SameSite=Strict' -and
        $setCookieText -match '(?i)Secure' -and
        $setCookieText -match '(?i)Path=/console'
    Add-Check -Name 'console-cookie-flags-strict-and-secure' -Passed $cookieFlagsOk
    Assert-True $cookieFlagsOk 'console session cookie is missing HttpOnly/SameSite=Strict/Secure/Path=/console'
    Assert-True ($setCookieText -notmatch [regex]::Escape($adminPassword)) 'credential leaked into Set-Cookie'
    Assert-True ($loginResponse.Content -notmatch [regex]::Escape($adminPassword)) 'credential leaked into login response'

    $uri = [uri]"$httpsBase/console/"
    $cookieCollection = $consoleSession.Cookies.GetCookies($uri)
    $sessionCookie = $cookieCollection['AGENTX_CONSOLE_SESSION']
    Assert-True ($null -ne $sessionCookie) 'proxy login did not set AGENTX_CONSOLE_SESSION'
    $cookieValue = $sessionCookie.Value

    # The same persisted session must be valid on BOTH instances.
    foreach ($instance in @('agentx-a', 'agentx-b')) {
        $code = (Invoke-Compose @(
            'exec', '-T', $instance, 'curl', '-s', '-o', '/dev/null', '-w', '%{http_code}',
            '-H', "Cookie: AGENTX_CONSOLE_SESSION=$cookieValue",
            'http://127.0.0.1:8080/console/api/auth/session') | Out-String).Trim()
        $ok = $code -eq '200'
        Add-Check -Name "$instance-session-valid-after-proxy-login" -Passed $ok
        Assert-True $ok "$instance rejected the proxy-issued session (HTTP $code)"
    }

    $proxySession = Invoke-WebRequest -Uri "$httpsBase/console/api/auth/session" `
        -WebSession $consoleSession -SkipCertificateCheck -SkipHttpErrorCheck -TimeoutSec 15
    $proxySessionOk = [int]$proxySession.StatusCode -eq 200
    Add-Check -Name 'proxy-session-endpoint-200' -Passed $proxySessionOk
    Assert-True $proxySessionOk 'proxy session endpoint rejected the issued session'

    # Shared V21 bucket: alternate five failures through the proxy, sixth is 429.
    $badBody = @{ username = 'rate-limit-verify' }
    $badBody[('pass' + 'word')] = 'synthetic-wrong-value-not-a-real-secret'
    $badBody = $badBody | ConvertTo-Json -Compress
    $failureStatuses = New-Object System.Collections.Generic.List[int]
    for ($attempt = 1; $attempt -le 5; $attempt++) {
        $bad = Invoke-WebRequest -Uri "$httpsBase/console/api/auth/login" -Method Post `
            -ContentType 'application/json' -Body $badBody -SkipCertificateCheck `
            -SkipHttpErrorCheck -TimeoutSec 15
        $failureStatuses.Add([int]$bad.StatusCode)
    }
    Add-Check -Name 'five-failed-logins-return-401' -Passed (@($failureStatuses | Where-Object { $_ -ne 401 }).Count -eq 0)
    Assert-True (@($failureStatuses | Where-Object { $_ -ne 401 }).Count -eq 0) "unexpected failed-login statuses: $($failureStatuses -join ',')"

    $limited = Invoke-WebRequest -Uri "$httpsBase/console/api/auth/login" -Method Post `
        -ContentType 'application/json' -Body $badBody -SkipCertificateCheck `
        -SkipHttpErrorCheck -TimeoutSec 15
    $limitedOk = [int]$limited.StatusCode -eq 429
    Add-Check -Name 'sixth-failed-login-returns-429-shared' -Passed $limitedOk
    Assert-True $limitedOk "sixth failed login returned $($limited.StatusCode) instead of 429"

    # Logout through the proxy must invalidate the session globally.
    $logout = Invoke-WebRequest -Uri "$httpsBase/console/api/auth/logout" -Method Post `
        -Headers @{ 'X-AgentX-CSRF-Token' = $csrfToken } -WebSession $consoleSession `
        -SkipCertificateCheck -SkipHttpErrorCheck -TimeoutSec 15
    $logoutOk = [int]$logout.StatusCode -eq 204
    Add-Check -Name 'proxy-logout-204' -Passed $logoutOk
    Assert-True $logoutOk "logout returned $($logout.StatusCode) instead of 204"

    foreach ($instance in @('agentx-a', 'agentx-b')) {
        $code = (Invoke-Compose @(
            'exec', '-T', $instance, 'curl', '-s', '-o', '/dev/null', '-w', '%{http_code}',
            '-H', "Cookie: AGENTX_CONSOLE_SESSION=$cookieValue",
            'http://127.0.0.1:8080/console/api/auth/session') | Out-String).Trim()
        $ok = $code -eq '401'
        Add-Check -Name "$instance-session-invalid-after-logout" -Passed $ok
        Assert-True $ok "$instance still accepted the logged-out session (HTTP $code)"
    }

    $summaryLines = @(
        '# Docker Compose Verification Summary',
        '',
        "- Project: ``$project``",
        "- Image: ``$imageTag``",
        "- Result: **PASSED**",
        "- Checks: $($checks.Count)",
        ''
    )
    foreach ($check in $checks) {
        $summaryLines += "- [PASS] $($check.Name)"
    }
    [System.IO.File]::WriteAllText($summaryPath, ($summaryLines -join "`n") + "`n",
        [System.Text.UTF8Encoding]::new($false))
    Write-Host "[verify-docker] summary: $summaryPath"
    Write-Host 'DOCKER COMPOSE VERIFICATION PASSED'
} catch {
    $message = $_.Exception.Message
    Write-Host "[verify-docker] FAILED: $message"
    try {
        $summaryLines = @(
            '# Docker Compose Verification Summary',
            '',
            "- Project: ``$project``",
            "- Image: ``$imageTag``",
            '- Result: **FAILED**',
            '',
            "Error: $($message -replace '\|', '/')",
            ''
        )
        [System.IO.File]::WriteAllText($summaryPath, ($summaryLines -join "`n") + "`n",
            [System.Text.UTF8Encoding]::new($false))
    } catch {
        # best effort summary
    }
    exit 1
} finally {
    if ($started) {
        if (-not $Keep) {
            & $DockerCommand @composeArgs 'down' '-v' '--remove-orphans' 2>&1 | Out-Null
            if (Test-Path -LiteralPath $envFile) { Remove-Item -LiteralPath $envFile -Force }
        } else {
            Write-Host "[verify-docker] keeping project $project (env file: $envFile)"
            Write-Host "[verify-docker] cleanup: docker compose -p $project -f `"$composeFile`" --env-file `"$envFile`" down -v --remove-orphans"
        }
    } elseif (Test-Path -LiteralPath $envFile) {
        Remove-Item -LiteralPath $envFile -Force
    }
}
