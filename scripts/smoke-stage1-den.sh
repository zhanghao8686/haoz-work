#!/usr/bin/env bash
set -euo pipefail

# 阶段 1 企业控制面（openwork-den）与客户端契约冒烟脚本
# 用法：BASE_URL=http://127.0.0.1:1024 EMAIL=xxx PASSWORD=xxx ./scripts/smoke-stage1-den.sh

BASE_URL="${BASE_URL:-http://127.0.0.1:1024}"
EMAIL="${EMAIL:?请提供测试邮箱 EMAIL}"
PASSWORD="${PASSWORD:?请提供测试密码 PASSWORD}"

echo "[1/5] 检查内置 /login 页面..."
curl -fsS "${BASE_URL}/login?redirect_uri=openwork://auth/callback" | grep -q "登录 Haoz Work"

echo "[2/5] 登录并获取会话令牌..."
TOKEN=$(curl -fsS -X POST "${BASE_URL}/v1/auth/login" \
  -H "Content-Type: application/json" \
  -d "{\"email\":\"${EMAIL}\",\"password\":\"${PASSWORD}\",\"clientType\":\"web\"}" \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['token'])")

echo "[3/5] 验证身份、组织、策略与受管资源接口..."
for ep in /v1/me /v1/me/orgs /v1/org /v1/me/desktop-config /v1/resources /v1/me/prompts /v1/features /v1/me/activation /v1/org/inventory-revision /v1/resolved-plugins /v1/mcp-connections /v1/marketplaces; do
  code=$(curl -s -o /dev/null -w "%{http_code}" "${BASE_URL}${ep}" -H "Authorization: Bearer ${TOKEN}")
  echo "  GET ${ep} -> ${code}"
  test "${code}" = "200"
done

echo "[4/5] 验证诊断上报返回 204..."
code=$(curl -s -o /dev/null -w "%{http_code}" -X POST "${BASE_URL}/v1/diagnostics/desktop-startup" \
  -H "Authorization: Bearer ${TOKEN}" -H "Content-Type: application/json" -d "{}")
test "${code}" = "204"

echo "[5/5] 验证二期接口返回 501..."
code=$(curl -s -o /dev/null -w "%{http_code}" "${BASE_URL}/v1/cloud/instance" -H "Authorization: Bearer ${TOKEN}")
test "${code}" = "501"

echo "[PASS] 阶段 1 控制面冒烟全绿。"
