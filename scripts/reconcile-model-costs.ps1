<#
.SYNOPSIS
Compares AgentX recorded model costs with a provider settlement CSV.

.DESCRIPTION
Reads GET /v1/admin/costs/summary (or -SummaryFile, the saved JSON response)
and compares each (modelName, currency) totalCost with a CSV containing
modelName, currency and totalCost. Exit 0 when every group matches within
Tolerance; exit 1 when any group differs. The admin key should normally come
from AGENTX_ADMIN_KEY and is never printed. This helper is read-only; it does
not upload invoices, adjust platform costs or claim the estimate is a bill.
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = '',
    [string]$AdminKey = '',
    [string]$From = '',
    [string]$To = '',
    [Parameter(Mandatory = $true)]
    [string]$InvoiceCsv = '',
    [string]$SummaryFile = '',
    [decimal]$Tolerance = 0.000001
)

$ErrorActionPreference = 'Stop'
function ConvertTo-InvariantDecimal {
    param([object]$Value, [string]$Label)
    if ($null -eq $Value -or [string]::IsNullOrWhiteSpace([string]$Value)) {
        throw "$Label is required"
    }
    $text = if ($Value -is [string]) {
        $Value.Trim()
    } else {
        [Convert]::ToString($Value, [Globalization.CultureInfo]::InvariantCulture)
    }
    $parsed = [decimal]::Parse(
        $text, [Globalization.NumberStyles]::Number,
        [Globalization.CultureInfo]::InvariantCulture)
    if ($parsed -lt 0) { throw "$Label must not be negative" }
    return $parsed
}

function Get-GroupKey {
    param([string]$Model, [string]$Currency)
    return $Model.Trim() + [char]0 + $Currency.Trim().ToUpperInvariant()
}

if (-not (Test-Path -LiteralPath $InvoiceCsv -PathType Leaf)) {
    throw "InvoiceCsv not found: $InvoiceCsv"
}
if ($Tolerance -lt 0) { throw 'Tolerance must not be negative' }

$header = Get-Content -LiteralPath $InvoiceCsv -TotalCount 1
foreach ($name in @('modelName', 'currency', 'totalCost')) {
    if ($header -notmatch "(?i)(^|,)\s*`"?$name`"?\s*(,|$)") {
        throw "InvoiceCsv must contain header modelName,currency,totalCost"
    }
}

$invoice = @{}
foreach ($row in @(Import-Csv -LiteralPath $InvoiceCsv)) {
    if ($null -eq $row) { continue }
    $model = [string]$row.modelName
    $currency = [string]$row.currency
    if ([string]::IsNullOrWhiteSpace($model) -or [string]::IsNullOrWhiteSpace($currency)) {
        throw 'InvoiceCsv contains a row with empty modelName or currency'
    }
    $key = Get-GroupKey $model $currency
    if ($invoice.ContainsKey($key)) {
        throw "InvoiceCsv contains duplicate modelName/currency: $model/$currency"
    }
    $invoice[$key] = ConvertTo-InvariantDecimal $row.totalCost 'totalCost'
}

if ($SummaryFile) {
    if (-not (Test-Path -LiteralPath $SummaryFile -PathType Leaf)) {
        throw "SummaryFile not found: $SummaryFile"
    }
    $summary = Get-Content -LiteralPath $SummaryFile -Raw | ConvertFrom-Json
} else {
    if (-not $BaseUrl) { throw 'BaseUrl is required unless SummaryFile is provided' }
    $base = [uri]$BaseUrl
    if ($base.Scheme -ne 'https' -and $base.Scheme -ne 'http') {
        throw 'BaseUrl must be an absolute http(s) URL'
    }
    $isLoopback = $base.Host -in @('localhost', '127.0.0.1', '::1')
    if ($base.Scheme -eq 'http' -and -not $isLoopback) {
        throw 'BaseUrl must use https unless it is a loopback address'
    }
    if (-not $AdminKey) { $AdminKey = $env:AGENTX_ADMIN_KEY }
    if (-not $AdminKey) { throw 'set AGENTX_ADMIN_KEY or pass -AdminKey (never commit it)' }
    if (-not $From -or -not $To) { throw 'From and To are required with BaseUrl' }
    $fromText = [uri]::EscapeDataString($From)
    $toText = [uri]::EscapeDataString($To)
    $uri = "$($BaseUrl.TrimEnd('/'))/v1/admin/costs/summary?from=$fromText&to=$toText"
    $summary = Invoke-RestMethod -Method Get -Uri $uri -TimeoutSec 30 -Headers @{
        'X-AgentX-Admin-Key' = $AdminKey
    }
    if ($summary.from -ne $From -or $summary.to -ne $To) {
        throw 'Summary response did not echo the requested window'
    }
}

$platform = @{}
foreach ($line in @($summary.models)) {
    if ($null -eq $line) { continue }
    $key = Get-GroupKey ([string]$line.modelName) ([string]$line.currency)
    if ($platform.ContainsKey($key)) { throw 'summary contains duplicate model/currency' }
    $platform[$key] = ConvertTo-InvariantDecimal $line.totalCost 'summary totalCost'
}

$differences = 0
$keys = @($invoice.Keys) + @($platform.Keys) | Sort-Object -Unique
foreach ($key in $keys) {
    $invoiceValue = if ($invoice.ContainsKey($key)) { $invoice[$key] } else { [decimal]0 }
    $platformValue = if ($platform.ContainsKey($key)) { $platform[$key] } else { [decimal]0 }
    $difference = $platformValue - $invoiceValue
    $matched = [Math]::Abs($difference) -le $Tolerance
    $model = $key.Split([char]0)[0]
    $currency = $key.Split([char]0)[1]
    if (-not $matched) { $differences++ }
    $label = if ($matched) { 'OK' } else { 'DIFF' }
    Write-Output ($label + " model=$model currency=$currency " +
        "platform=$platformValue invoice=$invoiceValue difference=$difference")
}
if ($differences -gt 0) {
    Write-Output "RECONCILIATION FAILED: $differences differences"
    exit 1
}
Write-Output 'RECONCILIATION PASSED'
exit 0
