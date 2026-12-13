# Runs the whole script of the current version (core/src/main/resources/db/<version>/update.sql, the version of the
# parent pom) on local dev databases, so a database marked with that version also gets the sections added to the script
# since it was first run (3.7.0, exchange step 2: the dev databases had been marked 3.7.0 by the script's first sections,
# the later ones run by hand on the databases of each step only; a start adds new columns, never a type or a
# nullability). The script is re-runnable: each statement is guarded and changes nothing the second time.
#
#   devenv\db-update.ps1                         every database on localhost whose APP_VERSION is the current version
#   devenv\db-update.ps1 -Databases a,b          these databases (one at the previous version is upgraded by the script)
#   devenv\db-update.ps1 -List                   only lists the databases it would run on
#
# Store A (pos_db_prod, data must not change) is never touched, even when named. No backup is made. The SQL Server
# password is read at run time from the head office's machine file (configs/dev/headoffice.properties), never printed.
# Run it from PowerShell, not piped (as the other devenv scripts): its output is the scripts' PRINT lines per database.
param(
	[string[]]$Databases,
	[switch]$List
)
. "$PSScriptRoot\common.ps1"

$Protected = @('pos_db_prod')

[xml]$pom = Get-Content (Join-Path $DevRepo 'pom.xml') -Raw
$version = $pom.project.version
$script = Join-Path $DevRepo "core\src\main\resources\db\$version\update.sql"
if (-not (Test-Path $script)) { throw "No script for version $version : $script" }

# -Databases a,b from powershell -File arrives as one string: split it
$Databases = @($Databases | ForEach-Object { "$_" -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })

$env:SQLCMDPASSWORD = Get-DevDbPassword 'headoffice'
# sqlcmd's messages on stderr are output here, not a stop (common.ps1 sets Stop; PowerShell 5.1 wraps native stderr)
$ErrorActionPreference = 'Continue'
try {
	if (-not $Databases) {
		# Every online user database with an APP_VERSION table at this version (sys.databases, then one query each)
		$all = & $DevSqlCmd -S localhost -U sa -d master -b -W -h -1 -Q "SET NOCOUNT ON; SELECT name FROM sys.databases WHERE database_id > 4 AND state = 0 ORDER BY name"
		if ($LASTEXITCODE -ne 0) { throw "sqlcmd could not list the databases: $all" }
		$Databases = @()
		foreach ($db in ($all | ForEach-Object { "$_".Trim() } | Where-Object { $_ })) {
			$v = & $DevSqlCmd -S localhost -U sa -d $db -W -h -1 -Q "SET NOCOUNT ON; IF OBJECT_ID(N'APP_VERSION', N'U') IS NOT NULL SELECT TOP 1 version FROM APP_VERSION"
			if ($LASTEXITCODE -eq 0 -and ("$v".Trim() -eq $version)) { $Databases += $db }
		}
	}
	$Databases = @($Databases | Where-Object { $_ })
	$refused = @($Databases | Where-Object { $Protected -contains $_ })
	foreach ($db in $refused) { Write-Output "$db : never touched (store A, data must not change)" }
	$Databases = @($Databases | Where-Object { $Protected -notcontains $_ })

	Write-Output "Script: $script (version $version)"
	Write-Output ("Databases: " + ($(if ($Databases.Count) { $Databases -join ', ' } else { '(none)' })))
	if ($List) { return }

	$summary = @()
	foreach ($db in $Databases) {
		Write-Output ""
		Write-Output "=== $db ==="
		# -I: QUOTED_IDENTIFIER ON (filtered indexes); -f 65001: the script is UTF-8; -b: stop at an error and say so
		$out = & $DevSqlCmd -S localhost -U sa -d $db -b -I -f 65001 -i $script 2>&1
		$code = $LASTEXITCODE
		$out | ForEach-Object { "$_".TrimEnd() } | Where-Object { $_ } | ForEach-Object { Write-Output "  $_" }
		$after = & $DevSqlCmd -S localhost -U sa -d $db -W -h -1 -Q "SET NOCOUNT ON; SELECT TOP 1 version FROM APP_VERSION"
		$summary += ("{0,-26} exit {1}  APP_VERSION {2}" -f $db, $code, "$after".Trim())
	}
	Write-Output ""
	Write-Output "Summary:"
	$summary | ForEach-Object { Write-Output "  $_" }
} finally {
	Remove-Item Env:SQLCMDPASSWORD -ErrorAction SilentlyContinue
}
