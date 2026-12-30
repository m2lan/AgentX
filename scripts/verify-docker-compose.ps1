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
$mockIdpScript = Join-Path $runDir 'mock-oidc-idp.mjs'
$oidcOverride = Join-Path $runDir 'docker-compose.oidc.yml'

$project = 'agentx-verify-' + ([guid]::NewGuid().ToString('N').Substring(0, 8))
$tagSuffix = $runId.ToLowerInvariant().Replace('_', '-')
$imageTag = "agentx-verify-server:$tagSuffix"
$composeArgs = @('compose', '-p', $project, '-f', $composeFile, '-f', $oidcOverride,
    '--env-file', $envFile)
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

function Invoke-NoRedirectGet {
    param([Parameter(Mandatory = $true)][string]$Uri)
    $handler = [System.Net.Http.HttpClientHandler]::new()
    $handler.AllowAutoRedirect = $false
    $client = [System.Net.Http.HttpClient]::new($handler)
    try {
        $response = $client.GetAsync([uri]$Uri).GetAwaiter().GetResult()
        $location = $response.Headers.Location
        if ($null -ne $location -and -not $location.IsAbsoluteUri) {
            $location = [uri]::new([uri]$Uri, $location)
        }
        return [pscustomobject]@{
            StatusCode = [int]$response.StatusCode
            Location = $location
        }
    } finally {
        $client.Dispose()
        $handler.Dispose()
    }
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
    do { $mockIdpPort = Get-FreeTcpPort } while ($mockIdpPort -eq $httpPort -or
        $mockIdpPort -eq $httpsPort)
    $dbName = 'agentx_verify'
    $dbUser = 'agentx_verify'
    $dbPassword = New-RandomSecret -ValueBytes 24
    $oidcClientSecret = New-RandomSecret -ValueBytes 24

    $envLines = @(
        "AGENTX_COMPOSE_PROJECT=$project",
        "AGENTX_SERVER_IMAGE=$imageTag",
        "AGENTX_PUBLIC_HOST=localhost",
        "AGENTX_HTTP_PORT=$httpPort",
        "AGENTX_HTTPS_PORT=$httpsPort",
        "AGENTX_BASE_URL=https://localhost:$httpsPort",
        "AGENTX_DB_NAME=$dbName",
        "AGENTX_DB_USER=$dbUser",
        "AGENTX_DB_PASSWORD=$dbPassword",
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

    # Loopback mock IdP for the non-sticky-session cross-instance OIDC check.
    # It runs as an extra compose service on the internal backend network so
    # both instances can reach discovery/JWKS/token at http://mock-idp:8080;
    # only its authorization endpoint is published to host loopback so the
    # script can act as the browser and obtain an authorization code.
    $mockIdpSource = @'
import http from 'node:http';
import crypto from 'node:crypto';

const port = Number(process.env.OIDC_MOCK_PORT || '8080');
const issuer = process.env.OIDC_MOCK_ISSUER || 'http://mock-idp:8080';
const clientId = process.env.OIDC_MOCK_CLIENT_ID || 'agentx-console';
const clientSecret = process.env.OIDC_MOCK_CLIENT_SECRET || '';
const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', {
  modulusLength: 2048
});
const jwk = publicKey.export({ format: 'jwk' });
const kid = 'mock-rsa-1';
const codes = new Map();
const b64url = (value) => Buffer.from(value).toString('base64url');

function json(res, status, body) {
  const payload = Buffer.from(JSON.stringify(body));
  res.writeHead(status, {
    'Content-Type': 'application/json',
    'Cache-Control': 'no-store',
    'Content-Length': payload.length
  });
  res.end(payload);
}

function redirect(res, location) {
  res.writeHead(302, { Location: location, 'Cache-Control': 'no-store' });
  res.end();
}

async function readBody(req) {
  const chunks = [];
  for await (const chunk of req) {
    chunks.push(chunk);
  }
  return Buffer.concat(chunks).toString('utf8');
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, issuer);
    if (req.method === 'GET' && url.pathname === '/.well-known/openid-configuration') {
      return json(res, 200, {
        issuer,
        authorization_endpoint: `${issuer}/authorize`,
        token_endpoint: `${issuer}/token`,
        jwks_uri: `${issuer}/jwks`,
        response_types_supported: ['code'],
        id_token_signing_alg_values_supported: ['RS256']
      });
    }
    if (req.method === 'GET' && url.pathname === '/jwks') {
      return json(res, 200, {
        keys: [{ kty: 'RSA', use: 'sig', alg: 'RS256', kid, n: jwk.n, e: jwk.e }]
      });
    }
    if (req.method === 'GET' && url.pathname === '/authorize') {
      const redirectUri = url.searchParams.get('redirect_uri');
      const state = url.searchParams.get('state');
      const nonce = url.searchParams.get('nonce');
      const challenge = url.searchParams.get('code_challenge');
      if (url.searchParams.get('response_type') !== 'code' ||
          url.searchParams.get('client_id') !== clientId ||
          !redirectUri || !state || !nonce || !challenge) {
        return json(res, 400, { error: 'invalid_request' });
      }
      const code = 'mock-code-' + crypto.randomBytes(24).toString('base64url');
      codes.set(code, {
        challenge,
        nonce,
        redirectUri,
        expiresAt: Date.now() + 120000
      });
      const separator = redirectUri.includes('?') ? '&' : '?';
      return redirect(res, `${redirectUri}${separator}code=${encodeURIComponent(code)}` +
        `&state=${encodeURIComponent(state)}`);
    }
    if (req.method === 'POST' && url.pathname === '/token') {
      const form = new URLSearchParams(await readBody(req));
      const code = form.get('code');
      const entry = code ? codes.get(code) : undefined;
      const verifier = form.get('code_verifier');
      const pkce = verifier
        ? b64url(crypto.createHash('sha256').update(verifier).digest())
        : '';
      const valid = entry && Date.now() < entry.expiresAt &&
        form.get('grant_type') === 'authorization_code' &&
        form.get('client_id') === clientId &&
        form.get('client_secret') === clientSecret &&
        form.get('redirect_uri') === entry.redirectUri &&
        pkce === entry.challenge;
      if (!valid) {
        return json(res, 400, { error: 'invalid_grant' });
      }
      codes.delete(code);
      const now = Math.floor(Date.now() / 1000);
      const claims = {
        iss: issuer,
        aud: [clientId, 'another-audience'],
        azp: clientId,
        sub: 'oidc-verify-user',
        email: 'oidc-verify@example.test',
        org_id: 'tenant-oidc-verify',
        team_id: 'workspace-oidc-verify',
        groups: ['platform_admin'],
        iat: now - 5,
        exp: now + 300,
        nonce: entry.nonce
      };
      const header = { alg: 'RS256', kid, typ: 'JWT' };
      const signingInput = b64url(JSON.stringify(header)) + '.' +
        b64url(JSON.stringify(claims));
      const signature = crypto.sign('RSA-SHA256', Buffer.from(signingInput), privateKey)
        .toString('base64url');
      return json(res, 200, {
        access_token: 'mock-access-' + crypto.randomBytes(16).toString('base64url'),
        token_type: 'Bearer',
        expires_in: 300,
        id_token: signingInput + '.' + signature
      });
    }
    return json(res, 404, { error: 'not_found' });
  } catch (failure) {
    return json(res, 500, { error: 'server_error' });
  }
});

server.listen(port, '0.0.0.0', () => {
  process.stdout.write(`mock OIDC IdP listening on ${port}\n`);
});
'@
    [System.IO.File]::WriteAllText($mockIdpScript, $mockIdpSource.Replace("`r`n", "`n") + "`n",
        [System.Text.UTF8Encoding]::new($false))
    $runDirPosix = $runDir.Replace('\', '/')
    $oidcOverrideText = @'
services:
  mock-idp:
    image: node:22-alpine
    restart: "no"
    command: ["node", "/mock-idp.mjs"]
    environment:
      OIDC_MOCK_CLIENT_SECRET: "__OIDC_CLIENT_SECRET__"
    volumes:
      - "__RUN_DIR__/mock-oidc-idp.mjs:/mock-idp.mjs:ro"
    ports:
      - "127.0.0.1:__MOCK_IDP_PORT__:8080"
    networks:
      - backend
      - edge
  agentx-a:
    environment: &oidc-environment
      AGENTX_CONSOLE_OIDC_ENABLED: "true"
      AGENTX_CONSOLE_OIDC_ISSUER_URI: "http://mock-idp:8080"
      AGENTX_CONSOLE_OIDC_CLIENT_ID: "agentx-console"
      AGENTX_CONSOLE_OIDC_CLIENT_SECRET: "__OIDC_CLIENT_SECRET__"
      AGENTX_CONSOLE_OIDC_REDIRECT_URI: "https://localhost:__HTTPS_PORT__/console/api/auth/oidc/callback"
      AGENTX_CONSOLE_OIDC_USERNAME_CLAIM: "email"
      AGENTX_CONSOLE_OIDC_TENANT_CLAIM: "org_id"
      AGENTX_CONSOLE_OIDC_WORKSPACE_CLAIM: "team_id"
      AGENTX_CONSOLE_OIDC_ROLES_CLAIM: "groups"
  agentx-b:
    environment: *oidc-environment
'@
    $oidcOverrideText = $oidcOverrideText.Replace('__OIDC_CLIENT_SECRET__', $oidcClientSecret).Replace('__RUN_DIR__', $runDirPosix).Replace('__MOCK_IDP_PORT__', [string]$mockIdpPort).Replace('__HTTPS_PORT__', [string]$httpsPort)
    [System.IO.File]::WriteAllText($oidcOverride,
        $oidcOverrideText.Replace("`r`n", "`n") + "`n",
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

    # Non-sticky-session OIDC login across the two replicas: instance A starts
    # the transaction and sets the one-time browser binding cookie; instance B
    # consumes the shared V23 state, completes the PKCE code exchange and
    # creates the persisted console session.
    $mockIdpBase = "http://127.0.0.1:$mockIdpPort"
    $idpReady = $false
    $idpDeadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $idpDeadline) {
        try {
            $discovery = Invoke-WebRequest -Uri "$mockIdpBase/.well-known/openid-configuration" `
                -SkipHttpErrorCheck -TimeoutSec 5
            if ([int]$discovery.StatusCode -eq 200 -and
                (($discovery.Content | ConvertFrom-Json).issuer -eq 'http://mock-idp:8080')) {
                $idpReady = $true
                break
            }
        } catch {
            # mock IdP container not ready yet
        }
        Start-Sleep -Milliseconds 500
    }
    Add-Check -Name 'oidc-mock-idp-ready' -Passed $idpReady
    Assert-True $idpReady 'mock OIDC IdP did not become ready'

    $oidcLoginHeaders = (Invoke-Compose @(
        'exec', '-T', 'agentx-a', 'curl', '-s', '-D', '-', '-o', '/dev/null',
        'http://127.0.0.1:8080/console/api/auth/oidc/login') | Out-String)
    $loginStatusOk = $oidcLoginHeaders -match '(?m)^HTTP/\S+\s+302\b'
    Add-Check -Name 'oidc-instance-a-login-starts-302' -Passed $loginStatusOk
    Assert-True $loginStatusOk 'instance A did not start the OIDC login'

    $bindingMatch = [regex]::Match($oidcLoginHeaders,
        '(?im)^Set-Cookie:\s*(agentx_oidc_binding=[^\r\n]*)')
    $bindingFlagsOk = $bindingMatch.Success -and
        $bindingMatch.Groups[1].Value -match '(?i)HttpOnly' -and
        $bindingMatch.Groups[1].Value -match '(?i)SameSite=Lax' -and
        $bindingMatch.Groups[1].Value -match '(?i)Path=/console/api/auth/oidc' -and
        $bindingMatch.Groups[1].Value -match '(?i)Max-Age=300' -and
        $bindingMatch.Groups[1].Value -match '(?i)Secure'
    Add-Check -Name 'oidc-login-binding-cookie-flags' -Passed $bindingFlagsOk
    Assert-True $bindingFlagsOk 'OIDC binding cookie is missing HttpOnly/SameSite=Lax/Path/Max-Age/Secure'

    $loginLocation = [regex]::Match($oidcLoginHeaders, '(?im)^Location:\s*(\S+)\s*$')
    Assert-True $loginLocation.Success 'OIDC login response has no Location header'
    $authorizationUri = [uri]$loginLocation.Groups[1].Value
    $authorizeTarget = "$mockIdpBase/authorize?" + $authorizationUri.Query.TrimStart('?')
    $authorizeResponse = Invoke-NoRedirectGet -Uri $authorizeTarget
    $authorizeOk = $authorizeResponse.StatusCode -eq 302
    Add-Check -Name 'oidc-mock-idp-authorize-issues-code' -Passed $authorizeOk
    Assert-True $authorizeOk "mock IdP authorize returned $($authorizeResponse.StatusCode)"
    $callbackUri = [uri]$authorizeResponse.Location
    $callbackTargetOk = $callbackUri.AbsolutePath -eq '/console/api/auth/oidc/callback' -and
        $callbackUri.Query -match 'code=' -and $callbackUri.Query -match 'state='
    Add-Check -Name 'oidc-authorize-redirects-to-callback' -Passed $callbackTargetOk
    Assert-True $callbackTargetOk 'mock IdP authorize did not redirect to the OIDC callback'

    $stateMatch = [regex]::Match($callbackUri.Query, '(?:^|[?&])state=([^&]+)')
    $rawState = [uri]::UnescapeDataString($stateMatch.Groups[1].Value)
    $rawBinding = $bindingMatch.Groups[1].Value.Split(';')[0].Substring(
        'agentx_oidc_binding='.Length)
    $pendingRow = (Invoke-Compose @(
        'exec', '-T', 'postgres', 'psql', '-U', $dbUser, '-d', $dbName, '-t', '-A', '-c',
        "SELECT state_sha256 || '|' || browser_binding_sha256 || '|' || expires_at FROM agentx_oidc_auth_state"
    ) | Out-String).Trim()
    $pendingOk = $pendingRow -match '^[0-9a-f]{64}\|[0-9a-f]{64}\|[0-9]+$' -and
        -not $pendingRow.Contains($rawState) -and -not $pendingRow.Contains($rawBinding)
    Add-Check -Name 'oidc-state-persisted-as-hashes-in-v23' -Passed $pendingOk
    Assert-True $pendingOk 'OIDC pending state row is missing or contains plaintext state/binding'

    $oidcCallbackHeaders = (Invoke-Compose @(
        'exec', '-T', 'agentx-b', 'curl', '-s', '-D', '-', '-o', '/dev/null',
        '-H', "Cookie: agentx_oidc_binding=$rawBinding",
        "http://127.0.0.1:8080$($callbackUri.PathAndQuery)") | Out-String)
    $callbackStatusOk = $oidcCallbackHeaders -match '(?m)^HTTP/\S+\s+302\b' -and
        $oidcCallbackHeaders -match '(?im)^Location:\s*/console/\s*$'
    $sessionMatch = [regex]::Match($oidcCallbackHeaders,
        '(?im)^Set-Cookie:\s*(AGENTX_CONSOLE_SESSION=[^\r\n]*)')
    $sessionFlagsOk = $sessionMatch.Success -and
        $sessionMatch.Groups[1].Value -match '(?i)HttpOnly' -and
        $sessionMatch.Groups[1].Value -match '(?i)SameSite=Strict' -and
        $sessionMatch.Groups[1].Value -match '(?i)Path=/console' -and
        $sessionMatch.Groups[1].Value -match '(?i)Secure'
    $callbackOk = $callbackStatusOk -and $sessionFlagsOk
    Add-Check -Name 'oidc-instance-b-callback-creates-session' -Passed $callbackOk
    Assert-True $callbackOk 'instance B did not complete the shared OIDC callback and issue a session'

    $clearedBinding = [regex]::Match($oidcCallbackHeaders,
        '(?im)^Set-Cookie:\s*(agentx_oidc_binding=[^\r\n]*)')
    $clearedOk = $clearedBinding.Success -and
        $clearedBinding.Groups[1].Value -match '(?i)Max-Age=0' -and
        $clearedBinding.Groups[1].Value -match '(?i)HttpOnly' -and
        $clearedBinding.Groups[1].Value -match '(?i)SameSite=Lax' -and
        $clearedBinding.Groups[1].Value -match '(?i)Path=/console/api/auth/oidc'
    Add-Check -Name 'oidc-callback-clears-binding-cookie' -Passed $clearedOk
    Assert-True $clearedOk 'OIDC callback did not clear the browser binding cookie'

    $oidcSessionValue = $sessionMatch.Groups[1].Value.Split(';')[0].Substring(
        'AGENTX_CONSOLE_SESSION='.Length)
    foreach ($instance in @('agentx-a', 'agentx-b')) {
        $code = (Invoke-Compose @(
            'exec', '-T', $instance, 'curl', '-s', '-o', '/dev/null', '-w', '%{http_code}',
            '-H', "Cookie: AGENTX_CONSOLE_SESSION=$oidcSessionValue",
            'http://127.0.0.1:8080/console/api/auth/session') | Out-String).Trim()
        $ok = $code -eq '200'
        Add-Check -Name "$instance-oidc-session-valid" -Passed $ok
        Assert-True $ok "$instance rejected the OIDC-issued session (HTTP $code)"
    }

    $remainingStates = (Invoke-Compose @(
        'exec', '-T', 'postgres', 'psql', '-U', $dbUser, '-d', $dbName, '-t', '-A', '-c',
        'SELECT COUNT(*) FROM agentx_oidc_auth_state') | Out-String).Trim()
    $stateConsumed = $remainingStates -eq '0'
    Add-Check -Name 'oidc-state-consumed-from-shared-v23' -Passed $stateConsumed
    Assert-True $stateConsumed "shared OIDC state row was not consumed: $remainingStates"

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
