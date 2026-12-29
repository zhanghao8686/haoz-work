#!/usr/bin/env bash
# 全量后端回归。每次使用全新 PG17 和 Redis，不读取工作区 .env。
set -euo pipefail
umask 077
cd "$(dirname "${BASH_SOURCE[0]}")/.."

for tool in docker openssl mvn python3; do
  command -v "$tool" >/dev/null || { echo "缺少 $tool" >&2; exit 1; }
done

# 只接收 Maven 的离线及配置文件选项，不允许命令行改写测试数据源。
maven_options=(-B -ntp)
while (( $# )); do
  case "$1" in
    -o|--offline) maven_options+=(-o); shift ;;
    -s|--settings) maven_options+=(-s "${2:?请指定 Maven 配置文件}"); shift 2 ;;
    *) echo "用法：$0 [--offline] [--settings 文件]" >&2; exit 2 ;;
  esac
done

mkdir -p .tmp
run_dir=$(mktemp -d "$PWD/.tmp/haoz-tests.XXXXXXXX")
pg_id=''
redis_id=''
stage='启动容器'

# 只回收本轮取得的容器 ID 和随机临时目录，保留各模块的 Surefire 测试报告。
cleanup_test_environment() {
  if (( $? != 0 )); then printf '阶段 %s\n' "$stage" >&2; fi
  for container in "$redis_id" "$pg_id"; do
    if [[ -n "$container" ]]; then
      docker stop -t 3 "$container" >/dev/null || echo "未能回收测试容器 $container" >&2
    fi
  done
  if [[ "$run_dir" == "$PWD"/.tmp/haoz-tests.* ]]; then
    rm -r -- "$run_dir"
  fi
}
trap cleanup_test_environment EXIT
trap 'exit 130' INT TERM

POSTGRES_PASSWORD=$(openssl rand -hex 24)
DB_MIGRATOR_PASSWORD=$(openssl rand -hex 24)
DB_PASSWORD=$(openssl rand -hex 24)
export POSTGRES_PASSWORD DB_MIGRATOR_PASSWORD DB_PASSWORD
pg_id=$(docker run -d --rm -p 127.0.0.1::5432 -e POSTGRES_DB=haoz_work -e POSTGRES_USER=postgres \
  -e POSTGRES_PASSWORD -v "$PWD/deploy/init-db.sql:/bootstrap/init-db.sql:ro" \
  -v "$PWD/sql/postgresql:/bootstrap/migrations:ro" pgvector/pgvector:0.8.6-pg17)
redis_id=$(docker run -d --rm -p 127.0.0.1::6379 redis:7.4-alpine)
stage='等待就绪'
for attempt in {1..60}; do
  if docker exec "$pg_id" pg_isready -q -h 127.0.0.1 -U postgres -d haoz_work &&
     docker exec "$redis_id" redis-cli ping | grep -qx PONG; then
    break
  fi
  if (( attempt == 60 )); then echo '临时数据库或缓存未就绪' >&2; exit 1; fi
  sleep 1
done
stage='初始化数据库'
PG_CONTAINER="$pg_id" scripts/init-local-db.sh 2>&1 | tail -n 1
unset POSTGRES_PASSWORD DB_MIGRATOR_PASSWORD

stage='读取端口'
db_port=$(docker port "$pg_id" 5432/tcp | cut -d: -f2)
redis_port=$(docker port "$redis_id" 6379/tcp | cut -d: -f2)
[[ "$db_port" =~ ^[1-9][0-9]+$ && "$redis_port" =~ ^[1-9][0-9]+$ ]] || { echo '无法确定隔离端口' >&2; exit 1; }
mkdir -m 700 "$run_dir/kb"

# 清除宿主机的 Spring、邮件、数据库和模型配置。只向 Maven 进程传入新生成的测试参数。
for name in ${!SPRING_@} ${!OPENWORK_@} ${!MAIL_@} ${!REDIS_@} ${!DB_@}; do
  if [[ "$name" != DB_PASSWORD ]]; then unset "$name"; fi
done
unset MAVEN_ARGS MAVEN_OPTS JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS
export DB_HOST=127.0.0.1 DB_PORT="$db_port" DB_NAME=haoz_work DB_USERNAME=openwork_app
export REDIS_HOST=127.0.0.1 REDIS_PORT="$redis_port" REDIS_DATABASE=1 REDIS_PASSWORD=''
export localPath="$run_dir" PROJECT_LOG_DIRECTORY="$run_dir/logs" OPENWORK_KB_STORAGEDIR="$run_dir/kb"
export ADMIN_INIT_USERNAME=admin
ADMIN_INIT_PASSWORD="Aa7!$(openssl rand -hex 12)"
KNIFE4J_PASSWORD=$(openssl rand -hex 20)
OPENWORK_CRYPTO_MASTER_KEY_V1=$(openssl rand -base64 32)
OPENWORK_CRYPTO_TURN_KEY_V1=$(openssl rand -base64 32)
OPENWORK_CRYPTO_DIGEST_KEY_V1=$(openssl rand -base64 32)
export ADMIN_INIT_PASSWORD KNIFE4J_PASSWORD OPENWORK_CRYPTO_MASTER_KEY_V1 OPENWORK_CRYPTO_TURN_KEY_V1 OPENWORK_CRYPTO_DIGEST_KEY_V1

# 仅读取汇总，避免失败请求中的会话数据进入公开构建日志。
stage='Maven 回归'
report_suffix=$(openssl rand -hex 8)
mvn "${maven_options[@]}" -f backend/pom.xml -pl sa-admin -am "-Dsurefire.reportNameSuffix=$report_suffix" test 2>&1 |
  awk '/^\[(INFO|ERROR)\] Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$/ {print}
       /^\[INFO\] BUILD (SUCCESS|FAILURE)/ {print}
       /DependencyResolutionException|Could not resolve dependencies|Could not transfer artifact/ {print "类别 依赖解析"}
       /PluginResolutionException|NoPluginFoundForPrefixException/ {print "类别 插件解析"}
       /COMPILATION ERROR|Compilation failure/ {print "类别 编译失败"}
       /ProjectBuildingException|ModelParseException|Non-resolvable import POM/ {print "类别 构建配置"}
       /SurefireBooterForkException|forked VM terminated/ {print "类别 测试进程异常"}
       /There are test failures|<<< (FAILURE|ERROR)!/ {print "类别 测试失败"}
       /^\[ERROR\] +[A-Za-z0-9_$]+Test\.[A-Za-z0-9_$]+/ {
         sub(/[^A-Za-z0-9_$.].*$/, "", $2)
         print "用例 " $2
       }'
stage='核对报告'
python3 scripts/backend_reports.py "$report_suffix"
