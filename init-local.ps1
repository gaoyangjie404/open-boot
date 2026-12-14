$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (!(Test-Path .env)) {
    $lines = foreach ($key in 'MYSQL_ROOT_PASSWORD','DB_PASSWORD','REDIS_PASSWORD','MQ_PASSWORD','ORIGIN_ADMIN_PASSWORD') {
        $bytes = New-Object byte[] 24
        [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        "$key=$([Convert]::ToBase64String($bytes))"
    }
    Set-Content .env $lines -Encoding ascii
}
Get-Content .env | ForEach-Object {
    if ($_ -match '^([A-Z_]+)=(.+)$') { Set-Item "Env:$($Matches[1])" $Matches[2] }
}
