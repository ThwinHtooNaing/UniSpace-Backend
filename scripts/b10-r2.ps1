[CmdletBinding()]
param([switch]$Start)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$credentialFile = Join-Path $projectRoot '.env.r2'
$required = @('R2_ENDPOINT', 'R2_BUCKET', 'R2_ACCESS_KEY_ID', 'R2_SECRET_ACCESS_KEY')
$entries = @{}

if (!(Test-Path -LiteralPath $credentialFile -PathType Leaf)) {
    throw 'The project-root .env.r2 file is missing.'
}

$lineNumber = 0
foreach ($line in [IO.File]::ReadLines($credentialFile)) {
    $lineNumber++
    if ($line -match '^\s*(#.*)?$') { continue }
    if ($line -cnotmatch '^\s*([A-Z][A-Z0-9_]*)\s*=\s*(.*?)\s*$') {
        throw "Invalid .env.r2 assignment on line $lineNumber."
    }

    $name = $Matches[1]
    $value = $Matches[2]
    if ($name -cnotin $required -or $entries.ContainsKey($name)) {
        throw "Unexpected or duplicate .env.r2 assignment on line $lineNumber."
    }
    if ($value -cmatch '^"(.*)"$' -or $value -cmatch "^'(.*)'$") {
        $value = $Matches[1]
    }
    if ([string]::IsNullOrWhiteSpace($value)) {
        throw "Missing value for $name in .env.r2."
    }
    $entries[$name] = $value
}

foreach ($name in $required) {
    if (!$entries.ContainsKey($name)) {
        throw "Missing $name in .env.r2."
    }
}
if ($entries['R2_ENDPOINT'] -cnotmatch '^https://([0-9a-f]{32})\.r2\.cloudflarestorage\.com/?$') {
    throw 'R2_ENDPOINT must be the HTTPS Cloudflare R2 account endpoint.'
}
$accountId = $Matches[1]
foreach ($name in 'R2_ACCESS_KEY_ID', 'R2_SECRET_ACCESS_KEY') {
    if ($entries[$name] -cnotmatch '^[A-Za-z0-9_+./=-]+$') {
        throw "Invalid characters in $name."
    }
}

$bucket = 'unispace-dev'
$bucketMatches = $entries['R2_BUCKET'] -ceq $bucket
if (!$Start) {
    if (!$bucketMatches) {
        Write-Warning 'R2_BUCKET does not match unispace-dev. The read-only check targets unispace-dev.'
    }
    # Pass credentials over stdin. Skip the curl config file and suppress headers and response content.
    $curl = (Get-Command curl.exe -CommandType Application | Select-Object -First 1).Source
    $curlConfig = 'user = "' + $entries['R2_ACCESS_KEY_ID'] + ':' + $entries['R2_SECRET_ACCESS_KEY'] + '"'
    $uri = "https://$accountId.r2.cloudflarestorage.com/$bucket"
    $status = $curlConfig | & $curl -q --config - --aws-sigv4 'aws:amz:auto:s3' --head --proto '=https' --silent --connect-timeout 5 --max-time 20 --output NUL --write-out '%{http_code}' $uri
    if ($LASTEXITCODE -ne 0) {
        throw "R2 HEAD request failed before completion (curl exit $LASTEXITCODE)."
    }
    if ($status -cne '200') {
        throw "R2 rejected the signed HEAD request (HTTP $status)."
    }
    Write-Output 'Signed R2 HEAD request to unispace-dev succeeded (HTTP 200).'
    if (!$bucketMatches) {
        throw 'Correct R2_BUCKET in .env.r2 before starting B10 with this file.'
    }
    return
}

if (!$bucketMatches) {
    throw 'R2_BUCKET must match the approved B10 bucket unispace-dev.'
}

$java = [Diagnostics.ProcessStartInfo]::new()
$java.FileName = (Get-Command java.exe -CommandType Application | Select-Object -First 1).Source
$java.WorkingDirectory = $projectRoot
$java.Arguments = '-jar target/unispace-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=lan-dev --spring.config.location=classpath:/ --unispace.uploads.enabled=false'
$java.UseShellExecute = $false
$java.EnvironmentVariables['UNISPACE_UPLOADS_R2_ACCOUNT_ID'] = $accountId
$java.EnvironmentVariables['UNISPACE_UPLOADS_R2_BUCKET'] = $bucket
$java.EnvironmentVariables['UNISPACE_UPLOADS_R2_ACCESS_KEY_ID'] = $entries['R2_ACCESS_KEY_ID']
$java.EnvironmentVariables['UNISPACE_UPLOADS_R2_SECRET_ACCESS_KEY'] = $entries['R2_SECRET_ACCESS_KEY']

$process = [Diagnostics.Process]::Start($java)
try {
    $process.WaitForExit()
    exit $process.ExitCode
} finally {
    $process.Dispose()
}
