$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/init-local.ps1"
function Test-OriginSession($entry, $peer) {
    $body = @{tenant='default';username='admin';password=$env:ORIGIN_ADMIN_PASSWORD} | ConvertTo-Json
    $login = Invoke-RestMethod "$entry/api/auth/login" -Method Post -ContentType application/json -Body $body
    if (!$login.token) { throw 'Login failed' }
    $headers = @{'origin-token'=$login.token}
    try {
        $users = Invoke-RestMethod "$peer/api/system/users?tenantId=other" -Headers $headers
        if ('admin' -notin $users.username -or $users.passwordHash) { throw 'Unexpected user result' }
    } finally {
        Invoke-RestMethod "$peer/api/auth/logout" -Method Post -Headers $headers | Out-Null
    }
    try {
        Invoke-RestMethod "$entry/api/system/users" -Headers $headers | Out-Null
        throw 'Token still active'
    } catch {
        if ([int]$_.Exception.Response.StatusCode -ne 401) { throw }
    }
    Write-Host "$entry -> $peer OK"
}
Test-OriginSession 'http://127.0.0.1:18080' 'http://127.0.0.1:18090'
Test-OriginSession 'http://127.0.0.1:18090' 'http://127.0.0.1:18080'
