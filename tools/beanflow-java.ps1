# Internal helper for start-beanflow-jar.cmd. Never print credential values.
param([Parameter(Mandatory = $true, Position = 0)][string]$Jar,
      [Parameter(ValueFromRemainingArguments = $true)][string[]]$JavaArguments)
$ErrorActionPreference = 'Stop'

# Spring gives process environment variables priority over .env. Recover a newly
# saved Windows User variable when this terminal inherited an older environment.
if (-not $env:DB_PASSWORD -and -not $env:SPRING_DATASOURCE_PASSWORD) {
    $userPassword = [Environment]::GetEnvironmentVariable('DB_PASSWORD', 'User')
    if ($userPassword) { $env:DB_PASSWORD = $userPassword }
}

$hasPassword = [bool]($env:DB_PASSWORD -or $env:SPRING_DATASOURCE_PASSWORD)
if (-not $hasPassword -and (Test-Path -LiteralPath '.env' -PathType Leaf)) {
    # Inspect only; Spring itself parses the file. Never execute its contents.
    $hasPassword = [bool](Get-Content -LiteralPath '.env' | Where-Object {
        $_ -match '^\s*DB_PASSWORD\s*=\s*\S'
    } | Select-Object -First 1)
}
if (-not $hasPassword) {
    [Console]::Error.WriteLine('Thieu DB_PASSWORD. Hay cau hinh bien moi truong Windows User hoac DB_PASSWORD trong .env.')
    exit 1
}

& java '-Djavax.net.ssl.trustStoreType=Windows-ROOT' '-jar' $Jar @JavaArguments
exit $LASTEXITCODE
