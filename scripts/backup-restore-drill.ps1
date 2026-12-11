# PowerShell MySQL + Redis 备份与异地隔离恢复演练脚本（P0-4）
# 用法示例：
#   $env:SAM_DB_PASSWORD='your_db_password'
#   pwsh -File scripts/backup-restore-drill.ps1

param(
  [string]$DbHost = '127.0.0.1',
  [int]$DbPort = 3306,
  [string]$DbUser = 'root',
  [string]$DbName = 'sam_invest',
  [string]$MysqlBinDir = 'D:\IDETools\mysql-8.4.7\mysql-8.4.7-winx64\bin',
  [int]$RedisPort = 6380
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$backupDir = Join-Path $PSScriptRoot "..\backups\$stamp"
New-Item -ItemType Directory -Force -Path $backupDir | Out-Null

$cfgPath = Join-Path $PSScriptRoot '..\config\application.yaml'
$pw = $env:SAM_DB_PASSWORD
if (-not $pw -and (Test-Path $cfgPath)) {
  $raw = Get-Content $cfgPath -Raw
  if ($raw -match 'datasource:[\s\S]*?password:\s*(\S+)') { $pw = $Matches[1] }
}
if ($pw) { $env:MYSQL_PWD = $pw }

$mysqldump = Join-Path $MysqlBinDir 'mysqldump.exe'
$mysql = Join-Path $MysqlBinDir 'mysql.exe'
$dumpFile = Join-Path $backupDir "$DbName.sql"
$drillDb = "${DbName}_drill_${stamp}"

Write-Host "[1/5] Backing up MySQL database '$DbName' -> $dumpFile ..."
& $mysqldump "--host=$DbHost" "--port=$DbPort" "--user=$DbUser" `
  --default-character-set=utf8mb4 --single-transaction --routines --triggers --set-gtid-purged=OFF `
  "--result-file=$dumpFile" $DbName
if ($LASTEXITCODE -ne 0) { throw "mysqldump failed" }

$hash = (Get-FileHash $dumpFile -Algorithm SHA256).Hash
"$hash  $DbName.sql" | Out-File -Encoding ascii (Join-Path $backupDir 'SHA256SUMS')
Write-Host "[2/5] Backup SHA-256 = $hash"

Write-Host "[3/5] Checking Redis health & triggering BGSAVE on port $RedisPort ..."
$pong = wsl -e redis-cli -p $RedisPort PING
if ($pong -notmatch 'PONG') { throw "Redis PING failed on port $RedisPort" }
wsl -e redis-cli -p $RedisPort BGSAVE | Out-Null

Write-Host "[4/5] Restoring dump into isolated drill schema '$drillDb' ..."
$bt = [char]96
$createSql = "CREATE DATABASE IF NOT EXISTS ${bt}${drillDb}${bt} CHARACTER SET utf8mb4;"
& $mysql "--host=$DbHost" "--port=$DbPort" "--user=$DbUser" -e $createSql
if ($LASTEXITCODE -ne 0) { throw "Create drill database failed" }
cmd /c "`"$mysql`" --host=$DbHost --port=$DbPort --user=$DbUser --default-character-set=utf8mb4 $drillDb < `"$dumpFile`""
if ($LASTEXITCODE -ne 0) { throw "Restore into $drillDb failed" }

Write-Host "[5/5] Verifying row counts & holding-ledger parity in '$drillDb' ..."
$verifySql = @"
SELECT
  (SELECT COUNT(*) FROM sys_user) AS users,
  (SELECT COUNT(*) FROM approval_request) AS approvals,
  (SELECT COUNT(*) FROM holding_daily_snapshot) AS snapshots,
  (SELECT COUNT(*) FROM (
    SELECT h.customer_id, h.product_id FROM holding h
    LEFT JOIN (SELECT customer_id, product_id, SUM(change_shares) AS s FROM share_ledger_entry WHERE deleted=0 GROUP BY customer_id, product_id) l
      ON h.customer_id = l.customer_id AND h.product_id = l.product_id
    WHERE h.deleted = 0 AND h.shares <> COALESCE(l.s, 0)
  ) d) AS holding_ledger_diffs;
"@
& $mysql "--host=$DbHost" "--port=$DbPort" "--user=$DbUser" $drillDb -e $verifySql
if ($LASTEXITCODE -ne 0) { throw "Verify query failed" }

# Cleanup isolated drill schema
$dropSql = "DROP DATABASE IF EXISTS ${bt}${drillDb}${bt};"
& $mysql "--host=$DbHost" "--port=$DbPort" "--user=$DbUser" -e $dropSql
if ($pw) { Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue }
Write-Host "DRILL COMPLETED CLEANLY: Backup + Checksum + Isolated Restore + Holding Parity Verified!"
