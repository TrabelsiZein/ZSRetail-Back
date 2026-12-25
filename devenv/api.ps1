# API helpers of the dev scripts: login and calls that return the status and the body without throwing on 4xx/5xx.
. "$PSScriptRoot\common.ps1"

# 3.12.0 (docs/modules/sign-in.md, "The factory passwords"): a new database has admin alone, who chooses a password at the first sign-in.
# On the local instances of these scripts it is this one, for every user the scripts make.
$DevPassword = 'dev-only-2026'
# The passwords of a new database and of the databases of before 3.12.0.
$DevFactory = @{ admin = 'P@ssw0rd'; responsible = '123.0'; cashier = 'cashier' }
$DevRoles = @{ responsible = 'RESPONSIBLE'; cashier = 'POS_USER' }

# The minimum these sources accept.
$DevPosPage = [regex]::Match((Get-Content (Join-Path $DevRepo 'core\src\main\java\com\digithink\zsretail\core\config\PosPageNumber.java') -Raw), 'MINIMUM = (\d+)').Groups[1].Value

function Invoke-DevApi([string]$Name, [string]$Method, [string]$Path, $Body = $null, [string]$Token = $null,
		[int]$TimeoutSec = 60) {
	$uri = (Get-DevBaseUrl $Name) + $Path
	$headers = @{}
	if ($Token) { $headers['Authorization'] = "Bearer $Token" }
	# 3.12.0: a sale, a hold or an update without the number of the POS page is refused (PosPageGuard)
	if ($Path -match '^/(sales-header|exchange)') { $headers['X-Pos-Page-Number'] = $DevPosPage }
	$params = @{ Uri = $uri; Method = $Method; Headers = $headers; UseBasicParsing = $true; TimeoutSec = $TimeoutSec }
	if ($null -ne $Body) {
		$json = if ($Body -is [string]) { $Body } else { $Body | ConvertTo-Json -Depth 10 -Compress }
		$params['Body'] = [Text.Encoding]::UTF8.GetBytes($json)
		$params['ContentType'] = 'application/json; charset=utf-8'
	}
	$status = 0
	$content = $null
	try {
		$response = Invoke-WebRequest @params
		$status = [int]$response.StatusCode
		$content = [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
	} catch [System.Net.WebException] {
		$resp = $_.Exception.Response
		if (-not $resp) { return [pscustomobject]@{ Status = 0; Body = $null; Raw = $_.Exception.Message } }
		$status = [int]$resp.StatusCode
		$reader = New-Object IO.StreamReader($resp.GetResponseStream(), [Text.Encoding]::UTF8)
		$content = $reader.ReadToEnd()
	}
	$parsed = $null
	if ($content) { try { $parsed = $content | ConvertFrom-Json } catch { $parsed = $null } }
	return [pscustomobject]@{ Status = $status; Body = $parsed; Raw = $content }
}

# One try: the token, or the code of the refusal (empty: wrong login or password).
function Invoke-DevLogin([string]$Name, [string]$User, [string]$Password) {
	try {
		$response = Invoke-WebRequest -Uri ((Get-DevBaseUrl $Name) + '/login') -Method Post -UseBasicParsing -TimeoutSec 30 `
			-Headers @{ username = $User; password = $Password }
		return [pscustomobject]@{ Token = ($response.Content | ConvertFrom-Json).token; Code = $null }
	} catch [System.Net.WebException] {
		$resp = $_.Exception.Response
		if (-not $resp) { throw }
		$content = (New-Object IO.StreamReader($resp.GetResponseStream(), [Text.Encoding]::UTF8)).ReadToEnd()
		$code = $null
		try { $code = ($content | ConvertFrom-Json).code } catch { }
		return [pscustomobject]@{ Token = $null; Code = $code }
	}
}

# Signs in with the password of a database of before, else the dev one. A factory password that must be replaced becomes the dev one; a
# responsible or a cashier the database does not have is created by admin, as on the Users page. Both are said on the console.
function Get-DevToken([string]$Name, [string]$User = 'admin') {
	$login = Invoke-DevLogin $Name $User $DevPassword
	if ($login.Token) { return $login.Token }
	$login = Invoke-DevLogin $Name $User $DevFactory[$User]
	if ($login.Token) { return $login.Token }
	if ($login.Code -eq 'PASSWORD_CHANGE_REQUIRED') {
		$changed = Invoke-DevApi $Name POST '/login/password' @{ username = $User; password = $DevFactory[$User]; newPassword = $DevPassword }
		if ($changed.Status -ne 204) { throw "$($Name): the password of $User was not replaced ($($changed.Status) $($changed.Raw))" }
		Write-Host "$($Name): $User had the password of the installation; it is the dev one of devenv\api.ps1 now"
	} elseif ($DevRoles.ContainsKey($User)) {
		$admin = Get-DevToken $Name
		$role = (Invoke-DevApi $Name GET '/app-roles' $null $admin).Body | Where-Object { $_.name -eq $DevRoles[$User] }
		$made = Invoke-DevApi $Name POST '/user-account' @{ username = $User; fullName = $User; password = $DevPassword; appRoleId = $role.id } $admin
		if ($made.Status -ne 201) { throw "$($Name): $User cannot sign in with the dev password and was not created ($($made.Status) $($made.Raw))" }
		Write-Host "$($Name): the user $User was created with the dev password of devenv\api.ps1"
	} else {
		throw "$($Name): $User has another password than the ones of devenv\api.ps1"
	}
	return (Invoke-DevLogin $Name $User $DevPassword).Token
}

# Multipart upload of the license file (curl.exe: PowerShell 5.1 has no -Form).
function Send-DevLicense([string]$Name, [string]$Token, [string]$File) {
	$out = & curl.exe -s -o - -w "`n%{http_code}" -H "Authorization: Bearer $Token" -F "file=@$File;type=application/json" `
		((Get-DevBaseUrl $Name) + '/admin/license/upload')
	return $out
}
