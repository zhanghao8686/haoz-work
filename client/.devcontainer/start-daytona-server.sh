#!/usr/bin/env bash
# 本镜像仅预览员工端，后端由独立 Java 服务提供。
set -euo pipefail
cd /workspace/client
test -f ../LICENSE && test -f ../scripts/release-notices.mjs
node scripts/check-mit-compliance.mjs
CI=1 ELECTRON_SKIP_BINARY_DOWNLOAD=1 pnpm install --frozen-lockfile --filter @openwork/app...
pnpm build:web
exec pnpm --filter @openwork/app exec vite preview --host 127.0.0.1 --port "${OPENWORK_APP_PORT:-4173}" --strictPort
