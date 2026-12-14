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
        $scope = Invoke-RestMethod "$entry/api/system/users/scope" -Headers $headers
        $members = Invoke-RestMethod "$peer/api/system/users/page?tenantId=default&keyword=admin&size=10" -Headers $headers
        $admin = $members.items | Where-Object username -eq 'admin'
        if ($scope.home -ne 'default' -or !$admin.protectedAccount -or !$admin.enabled) { throw 'Unexpected admin scope' }
        $profile = Invoke-RestMethod "$entry/api/system/users/$($admin.id)" -Headers $headers
        if ($profile.tenantId -ne 'default' -or $profile.passwordHash) { throw 'Unexpected user detail' }
        $access = Invoke-RestMethod "$peer/api/system/access" -Headers $headers
        if (!$access.admin -or 'roles' -notin $access.menus.code) { throw 'Admin permissions missing' }
        $assignments = Invoke-RestMethod "$entry/api/system/users/options?tenantId=default" -Headers $headers
        if ('ADMIN' -notin $assignments.roles.code) { throw 'Admin role missing' }
        $roles = Invoke-RestMethod "$peer/api/system/organization/roles" -Headers $headers
        if ('MEMBER' -notin $roles.code) { throw 'Member role missing' }
        $logins = Invoke-RestMethod "$peer/api/system/audit/logins?result=success&username=admin&size=5" -Headers $headers
        if (!$logins.total -or $logins.failures -or !$logins.items[0].requestId) { throw 'Login audit failed' }
        $operations = Invoke-RestMethod "$entry/api/system/audit/operations?size=1" -Headers $headers
        if (!$operations.total -or !$operations.snapshot) { throw 'Operation audit failed' }
        $next = Invoke-RestMethod "$peer/api/system/audit/operations?size=1&snapshot=$($operations.snapshot)" -Headers $headers
        if ($next.total -ne $operations.total -or $next.items[0].id -ne $operations.items[0].id) { throw 'Audit snapshot changed' }
    } finally {
        Invoke-RestMethod "$peer/api/auth/logout" -Method Post -Headers $headers | Out-Null
    }
    try {
        Invoke-RestMethod "$entry/api/system/users" -Headers $headers | Out-Null
        throw 'Token still active'
    } catch {
        if ([int]$_.Exception.Response.StatusCode -ne 401) { throw }
    }
    try {
        Invoke-RestMethod "$peer/api/system/audit/logins" -Headers $headers | Out-Null
        throw 'Audit access after logout'
    } catch {
        if ([int]$_.Exception.Response.StatusCode -ne 401) { throw }
    }
    Write-Host "$entry -> $peer OK"
}
Test-OriginSession 'http://127.0.0.1:18080' 'http://127.0.0.1:18090'
Test-OriginSession 'http://127.0.0.1:18090' 'http://127.0.0.1:18080'
