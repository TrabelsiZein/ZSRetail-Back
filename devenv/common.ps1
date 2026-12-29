# Dev environment of the head office pair on this PC (head office plan, L2 from step 4).
# Dot-sourced by the other scripts. Store A (configs/dev/store-a.properties, pos_db_prod) is deliberately not listed:
# never started here. Each instance runs from its machine file in configs/ (task 9.3), given with -Dzsretail.machine-file.

$ErrorActionPreference = 'Stop'

$DevRepo   = Split-Path -Parent $PSScriptRoot                       # ...\Apps\ZSRetail-Back
$DevRoot   = 'C:\zsretail-dev'                                      # artifacts, pids, console output, work dirs
$DevJdk    = 'C:\Program Files\Java\jdk-21.0.10'
$DevMvnSettings = Join-Path $env:USERPROFILE '.m2\zsretail-settings.xml'
$DevSqlCmd = 'C:\Program Files\Microsoft SQL Server\Client SDK\ODBC\170\Tools\Binn\sqlcmd.exe'
$DevDeploy = Join-Path $DevRepo 'configs'                           # machine files (task 9.3; deploy until code cleanup step 7)

$DevInstances = [ordered]@{
	'headoffice' = @{ Type = 'headoffice'; Machine = 'dev\headoffice.properties'; Port = 888; Db = 'pos_headoffice'; Code = $null;     Log = 'C:\zsretail-headoffice\backend.log' }
	'store-b'    = @{ Type = 'store';      Machine = 'dev\store-b.properties';    Port = 555; Db = 'pos_store_b';    Code = 'STORE-B'; Log = 'C:\zsretail-store-b\backend.log' }
	'store-c'    = @{ Type = 'store';      Machine = 'dev\store-c.properties';    Port = 556; Db = 'pos_store_c';    Code = 'STORE-C'; Log = 'C:\zsretail-store-c\backend.log' }
	# 3.6.0, conventions step 6 (D2): a new installation whose promotions (and conventions) are the head office's; not in
	# the default list of start.ps1: started with -Instance store-d
	'store-d'    = @{ Type = 'store';      Machine = 'dev\store-d.properties';    Port = 559; Db = 'pos_store_d';    Code = 'STORE-D'; Log = 'C:\zsretail-store-d\backend.log' }
	# 3.6.0, conventions step 6 (N1): a second store of the head office's promotions, for the network counts; port 561
	# (560 is the demo store); started with -Instance store-e
	'store-e'    = @{ Type = 'store';      Machine = 'dev\store-e.properties';    Port = 561; Db = 'pos_store_e';    Code = 'STORE-E'; Log = 'C:\zsretail-store-e\backend.log' }
	# Rehearsal environment (devenv\rehearsal.ps1): beside the L2 instances, never started by start.ps1 without -Instance
	'reh-headoffice' = @{ Type = 'headoffice'; Machine = 'rehearsal\headoffice.properties'; Port = 889; Db = 'pos_rehearsal_ho'; Code = $null;     Log = 'C:\zsretail-rehearsal\headoffice\backend.log' }
	'reh-store-1'    = @{ Type = 'store';      Machine = 'rehearsal\store-1.properties';    Port = 557; Db = 'pos_rehearsal_s1'; Code = 'STORE-1'; Log = 'C:\zsretail-rehearsal\store-1\backend.log' }
	'reh-store-2'    = @{ Type = 'store';      Machine = 'rehearsal\store-2.properties';    Port = 558; Db = 'pos_rehearsal_s2'; Code = 'STORE-2'; Log = 'C:\zsretail-rehearsal\store-2\backend.log' }
}

# Code cleanup step 6.5: two applications, each its WAR (devenv\build.ps1 copies each to artifacts\<type>\ under the
# deploy name zsretailws and writes artifacts\latest-<type>.txt); an instance runs the application of its Type.
$DevApplications = [ordered]@{
	'store'      = @{ War = 'store\target\zsretail-store-*.war' }
	'headoffice' = @{ War = 'headoffice\target\zsretail-headoffice-*.war' }
}

# The exploded WAR an instance runs: the latest build of the application of its type.
function Get-DevArtifact([string]$Name) {
	$type = (Get-DevInstance $Name).Type
	$latest = Join-Path $DevRoot "artifacts\latest-$type.txt"
	if (-not (Test-Path $latest)) { throw "No $type artifact: run devenv\build.ps1 first" }
	$artifact = (Get-Content $latest -Raw).Trim()
	if (-not (Test-Path (Join-Path $artifact 'WEB-INF'))) { throw "$artifact is not an exploded WAR: run devenv\build.ps1" }
	return $artifact
}

# 3.13.0: the licence of this PC, made by LicenseGenerator: the last file of the version the application reads (the older ones are refused).
function Get-DevLicenseFile {
	$folder = Join-Path $DevRepo 'LicenseGenerator'
	$file = Get-ChildItem $folder -Filter 'license-*.json' | Where-Object { (Get-Content $_.FullName -Raw) -match '"version"\s*:\s*2\b' } |
		Sort-Object LastWriteTime -Descending | Select-Object -First 1
	if (-not $file) { throw "No licence of version 2 in ${folder}: make one with the ID of the Licence page (LICENSE_LOGIC.md)" }
	return $file.FullName
}

function Get-DevInstance([string]$Name) {
	if (-not $DevInstances.Contains($Name)) { throw "Unknown instance '$Name' (known: $($DevInstances.Keys -join ', '))" }
	return $DevInstances[$Name]
}

function Get-DevBaseUrl([string]$Name) {
	return "http://localhost:$((Get-DevInstance $Name).Port)/zsretail/api"
}

# The machine file of an instance (under configs): its preset, database, port, log, head office address and key.
function Get-DevMachineFile([string]$Name) {
	return Join-Path $DevDeploy (Get-DevInstance $Name).Machine
}

# The SQL Server password, read from the instance's machine file at run time (never copied anywhere).
function Get-DevDbPassword([string]$Name) {
	$file = Get-DevMachineFile $Name
	$match = Select-String -Path $file -Pattern '^spring.datasource.password=(.*)$'
	if (-not $match) { throw "No spring.datasource.password in $file" }
	return $match.Matches[0].Groups[1].Value.Trim()
}

# sqlcmd on a database; the password goes through SQLCMDPASSWORD for the call only. Returns the output lines.
function Invoke-DevSql([string]$Name, [string]$Query, [string]$Database) {
	$inst = Get-DevInstance $Name
	if (-not $Database) { $Database = $inst.Db }
	$env:SQLCMDPASSWORD = Get-DevDbPassword $Name
	try {
		# -I (QUOTED_IDENTIFIER ON): a table with a filtered index (ho_store, ux_ho_store_erp_customer_no) refuses
		# INSERT and UPDATE without it
		$out = & $DevSqlCmd -S localhost -U sa -d $Database -b -I -W -h -1 -s '|' -Q ("SET NOCOUNT ON; " + $Query) 2>&1
		if ($LASTEXITCODE -ne 0) { throw "sqlcmd failed on $Database : $out" }
		return @($out | Where-Object { $_ -ne $null -and "$_".Trim() -ne '' } | ForEach-Object { "$_".Trim() })
	} finally {
		Remove-Item Env:SQLCMDPASSWORD -ErrorAction SilentlyContinue
	}
}

function Get-DevPid([string]$Name) {
	$file = Join-Path $DevRoot "pids\$Name.pid"
	if (-not (Test-Path $file)) { return $null }
	$id = [int](Get-Content $file -Raw).Trim()
	$proc = Get-Process -Id $id -ErrorAction SilentlyContinue
	if ($proc -and $proc.ProcessName -eq 'java') { return $id }
	return $null
}

function Test-DevUp([string]$Name) {
	try {
		$null = Invoke-RestMethod -Uri ((Get-DevBaseUrl $Name) + '/config') -TimeoutSec 3
		return $true
	} catch {
		return $false
	}
}

# Writes a key=value line into an instance's machine file (replaced when the key is there, appended otherwise). Used to
# put the store's key (shown once by the head office) into its machine file; the instance reads it at its next start.
function Set-DevMachineValue([string]$Name, [string]$Key, [string]$Value) {
	$file = Get-DevMachineFile $Name
	$text = [IO.File]::ReadAllText($file)
	$pattern = '(?m)^' + [Text.RegularExpressions.Regex]::Escape($Key) + '=[^\r\n]*'   # keeps a CRLF line's \r
	if ([Text.RegularExpressions.Regex]::IsMatch($text, $pattern)) {
		$text = [Text.RegularExpressions.Regex]::Replace($text, $pattern, "$Key=$Value")
	} else {
		if (-not $text.EndsWith("`n")) { $text += "`n" }
		$text += "$Key=$Value`n"
	}
	[IO.File]::WriteAllText($file, $text, (New-Object Text.UTF8Encoding($false)))
	return $file
}
