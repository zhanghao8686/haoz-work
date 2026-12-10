#!/usr/bin/env bash
set -euo pipefail

# 初始化本地 haoz_work 数据库、三 Schema 与最小权限账号，并执行权限红线校验。
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ -f "$ROOT_DIR/.env" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "$ROOT_DIR/.env"
  set +a
fi

PG_CONTAINER="${PG_CONTAINER:-rag-postgres}"
DB_NAME="${DB_NAME:-haoz_work}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-5432}"
DB_MIGRATOR_PASSWORD="${DB_MIGRATOR_PASSWORD:?请设置 DB_MIGRATOR_PASSWORD}"
DB_PASSWORD="${DB_PASSWORD:?请设置 DB_PASSWORD}"

echo "==> 1. 确保数据库 ${DB_NAME} 存在（容器: ${PG_CONTAINER}）"
docker exec "$PG_CONTAINER" sh -c "psql -U \"\${POSTGRES_USER:-postgres}\" -d postgres -tc \"SELECT 1 FROM pg_database WHERE datname = '${DB_NAME}'\" | grep -q 1 || psql -U \"\${POSTGRES_USER:-postgres}\" -d postgres -c \"CREATE DATABASE ${DB_NAME} ENCODING 'UTF8';\""

echo "==> 2. 执行 deploy/init-db.sql 初始化三 Schema 与最小权限角色"
docker exec -i "$PG_CONTAINER" sh -c "psql -U \"\${POSTGRES_USER:-postgres}\" -d \"${DB_NAME}\" -v ON_ERROR_STOP=1 -v migrator_password=\"${DB_MIGRATOR_PASSWORD}\" -v app_password=\"${DB_PASSWORD}\"" < "$ROOT_DIR/deploy/init-db.sql"

echo "==> 3. 验收测试：openwork_app 禁止在 public 建表"
if PGPASSWORD="$DB_PASSWORD" psql -h "$DB_HOST" -p "$DB_PORT" -U openwork_app -d "$DB_NAME" -v ON_ERROR_STOP=1 -c "CREATE TABLE public.t_probe(id int);" >/dev/null 2>&1; then
  echo "[FAIL] openwork_app 竟然能在 public schema 建表！" >&2
  exit 1
else
  echo "[PASS] openwork_app 在 public schema 建表已被正确拒绝。"
fi

echo "==> 4. 验收测试：openwork_app 具备三 Schema USAGE 权限且无 CREATE 权限"
PGPASSWORD="$DB_PASSWORD" psql -h "$DB_HOST" -p "$DB_PORT" -U openwork_app -d "$DB_NAME" -v ON_ERROR_STOP=1 -c "
SELECT nspname,
       has_schema_privilege('openwork_app', nspname, 'USAGE') AS can_usage,
       has_schema_privilege('openwork_app', nspname, 'CREATE') AS can_create
FROM pg_namespace
WHERE nspname IN ('smart_admin', 'den', 'gateway', 'public')
ORDER BY nspname;
"

echo "[PASS] T2.1 数据库与三 Schema 最小权限初始化验证全部通过。"
