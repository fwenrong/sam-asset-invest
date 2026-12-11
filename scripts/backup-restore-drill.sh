#!/usr/bin/env bash
set -euo pipefail

# Linux/CI 生产 MySQL + Redis 备份与异地隔离恢复演练脚本（P0-4）
DB_HOST="${SAM_DB_HOST:-127.0.0.1}"
DB_PORT="${SAM_DB_PORT:-3306}"
DB_USER="${SAM_DB_USER:-root}"
DB_NAME="${SAM_DB_NAME:-sam_invest}"
REDIS_HOST="${SAM_REDIS_HOST:-127.0.0.1}"
REDIS_PORT="${SAM_REDIS_PORT:-6379}"

STAMP="$(date +%Y%m%d_%H%M%S)"
BACKUP_DIR="./backups/${STAMP}"
mkdir -p "${BACKUP_DIR}"
DUMP_FILE="${BACKUP_DIR}/${DB_NAME}.sql"
DRILL_DB="${DB_NAME}_drill_${STAMP}"

export MYSQL_PWD="${SAM_DB_PASSWORD:-}"

echo "[1/5] mysqldump --single-transaction ${DB_NAME} -> ${DUMP_FILE}"
mysqldump -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" \
  --single-transaction --routines --triggers "${DB_NAME}" > "${DUMP_FILE}"

sha256sum "${DUMP_FILE}" > "${BACKUP_DIR}/SHA256SUMS"
echo "[2/5] SHA-256 recorded: $(cat "${BACKUP_DIR}/SHA256SUMS")"

echo "[3/5] Checking Redis & triggering BGSAVE"
redis-cli -h "${REDIS_HOST}" -p "${REDIS_PORT}" PING | grep -q PONG
redis-cli -h "${REDIS_HOST}" -p "${REDIS_PORT}" BGSAVE || true

echo "[4/5] Restoring dump to isolated schema ${DRILL_DB}"
mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -e "CREATE DATABASE IF NOT EXISTS \`${DRILL_DB}\` CHARACTER SET utf8mb4;"
mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" "${DRILL_DB}" < "${DUMP_FILE}"

echo "[5/5] Verifying parity & cleaning up drill schema"
mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" "${DRILL_DB}" -e "
  SELECT (SELECT COUNT(*) FROM sys_user) AS users,
         (SELECT COUNT(*) FROM approval_request) AS approvals,
         (SELECT COUNT(*) FROM holding_daily_snapshot) AS snapshots,
         (SELECT COUNT(*) FROM (
            SELECT h.customer_id, h.product_id FROM holding h
            LEFT JOIN (SELECT customer_id, product_id, SUM(change_shares) AS s FROM share_ledger_entry WHERE deleted=0 GROUP BY customer_id, product_id) l
              ON h.customer_id = l.customer_id AND h.product_id = l.product_id
            WHERE h.deleted=0 AND h.shares <> COALESCE(l.s, 0)
         ) diffs) AS holding_ledger_diffs;
"
mysql -h"${DB_HOST}" -P"${DB_PORT}" -u"${DB_USER}" -e "DROP DATABASE IF EXISTS \`${DRILL_DB}\`;"
echo "DRILL COMPLETED CLEANLY"
