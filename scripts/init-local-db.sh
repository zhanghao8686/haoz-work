#!/usr/bin/env bash
set -euo pipefail

# 只操作显式指定的本地 PG17 容器，不加载或执行 .env 文件。
: "${PG_CONTAINER:?请指定隔离容器 PG_CONTAINER}" "${DB_MIGRATOR_PASSWORD:?}" "${DB_PASSWORD:?}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
docker exec -i -e DB_MIGRATOR_PASSWORD -e DB_PASSWORD "$PG_CONTAINER" sh -ec \
  'psql -Xq -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -' < "$root/deploy/bootstrap-postgres.sql"
result=$(docker exec -e DB_PASSWORD "$PG_CONTAINER" sh -ec \
  'PGPASSWORD="$DB_PASSWORD" psql -XAtq -h 127.0.0.1 -U openwork_app -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 -c "$1"' \
  sh "SELECT count(*) FROM pg_namespace WHERE nspname IN ('smart_admin','den','gateway','knowledge')
    AND has_schema_privilege(oid,'USAGE') AND NOT has_schema_privilege(oid,'CREATE')
    AND NOT has_schema_privilege('public','CREATE')")
[[ "$result" == 4 ]] || { echo '运行账号权限异常' >&2; exit 1; }
echo 'PG17 四域初始化及运行账号权限核验通过'
