param(
    [switch]$JsonOnly,
    [switch]$LowThinking = $true,
    [ValidateSet('gemini-3.8-flash', 'gemini-3.5-flash')]
    [string]$Model = 'gemini-3.5-flash'
)

# One synthetic request, no retries. Never print the key, headers or raw provider output.
$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($env:GEMINI_API_KEY)) {
    throw 'Run this in the PowerShell session that has GEMINI_API_KEY.'
}
Add-Type -AssemblyName System.Net.Http
$url = "https://generativelanguage.googleapis.com/v1beta/models/${Model}:generateContent"
"Model $Model"
$body = @{
    contents = @(@{ role = 'user'; parts = @(@{ text = 'Extract the currency code. Payment is 42 EUR.' }) })
    generationConfig = @{
        responseMimeType = 'application/json'
        responseJsonSchema = @{
            type = 'object'
            properties = @{ currency = @{ type = 'string' } }
            required = @('currency')
        }
    }
}
if ($JsonOnly) {
    $body.generationConfig.Remove('responseJsonSchema')
    'Mode JSON only'
} else {
    'Mode JSON with schema'
}
if ($LowThinking) {
    $body.generationConfig.thinkingConfig = @{ thinkingLevel = 'LOW' }
    'Thinking LOW'
}
$body = $body | ConvertTo-Json -Depth 10 -Compress

$handler = [System.Net.Http.HttpClientHandler]::new()
$handler.AllowAutoRedirect = $false
$client = [System.Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromSeconds(120)
$request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Post, $url)
$response = $null
$timer = [Diagnostics.Stopwatch]::new()
$phase = 'preparing request'
try {
    $request.Headers.Add('x-goog-api-key', $env:GEMINI_API_KEY.Trim())
    $request.Content = [System.Net.Http.StringContent]::new($body, [Text.Encoding]::UTF8, 'application/json')
    $phase = 'waiting for headers'
    $timer.Start()
    $response = $client.SendAsync($request, [System.Net.Http.HttpCompletionOption]::ResponseHeadersRead).GetAwaiter().GetResult()
    "HTTP $([int]$response.StatusCode) after $($timer.ElapsedMilliseconds) ms"


    $phase = 'reading body'
    $read = $response.Content.ReadAsStringAsync()
    if (!$read.Wait([int][Math]::Max(0L, 120000L - $timer.ElapsedMilliseconds))) {
        'Timeout reading body'
        return
    }
    $timer.Stop()
    $phase = 'validating JSON'
    if ($response.StatusCode -ne 200) {
        try {
            $status = ($read.Result | ConvertFrom-Json).error.status
            if ($status -cin @('UNAVAILABLE','RESOURCE_EXHAUSTED','INVALID_ARGUMENT','PERMISSION_DENIED','INTERNAL','DEADLINE_EXCEEDED')) {
                "Provider $status"
            }
        } catch { 'No JSON error details' }
        return
    }
    $candidate = ($read.Result | ConvertFrom-Json).candidates[0]
    $parts = $candidate.content.parts | Where-Object { !$_.thought }
    $json = $parts.text -join ''
    if ($JsonOnly) {
        $null = ConvertFrom-Json -InputObject $json
        if ($candidate.finishReason -ceq 'STOP' -and $json -cmatch '"EUR"') {
            'PASS JSON contains EUR'
        } else {
            'FAIL expected STOP and JSON containing EUR'
        }
        return
    }
    $result = ConvertFrom-Json -InputObject $json
    if ($candidate.finishReason -ceq 'STOP' -and $result.currency -is [string] -and $result.currency -ceq 'EUR') {
        'PASS currency=EUR'
    } else {
        'FAIL expected STOP and currency=EUR'
    }
} catch {
    "FAIL while $phase ($($_.Exception.GetBaseException().GetType().Name))"
} finally {
    "Total $($timer.ElapsedMilliseconds) ms"
    if ($response) { $response.Dispose() }
    $request.Dispose()
    $client.Dispose()
}
