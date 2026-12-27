import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { spawnSync } from "node:child_process";
import { test } from "node:test";

const start = readFileSync(new URL("./start-daytona-server.sh", import.meta.url), "utf8");
const image = readFileSync(new URL("./Dockerfile.daytona-server", import.meta.url), "utf8");

test("员工端预览不引入第三方服务源码、SMTP、数据库或控制面凭据", () => {
  assert.doesNotMatch(start + image, /git clone|mysql|smtp|DATABASE_URL|GATEWAY_|DEN_DB_|BETTER_AUTH/i);
  assert.match(start, /--host 127\.0\.0\.1/);
  assert.equal(spawnSync("bash", ["-n"], { input: start }).status, 0);
});

test("调用方挂载的当前源码经过检查和冻结安装才允许预览", () => {
  const steps = ["cd /workspace/client", "node scripts/check-mit-compliance.mjs", "pnpm install --frozen-lockfile", "pnpm build:web", "vite preview"];
  let index = -1;
  for (const step of steps) {
    assert.ok(start.indexOf(step) > index, step);
    index = start.indexOf(step);
  }
  assert.match(start, /set -euo pipefail/);
});

test("wrapper rejects workshop cohosting without --private before provider calls", () => {
  const result = spawnSync("bash", [".devcontainer/test-server-on-daytona.sh", "a".repeat(40)], {
    env: { ...process.env, OPENWORK_DEN_EXTRA_ENV_B64: Buffer.from("OPENWORK_WORKSHOP_PRIVATE_COHOST=1\n").toString("base64") },
    encoding: "utf8",
  });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /workshop private cohosting requires --private/);
});
