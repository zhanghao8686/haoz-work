#!/usr/bin/env node
// `pnpm check api-contract`: build the Den API contract from the current
// sources (reused when nothing changed) and lint it against the baseline, the
// same lint the API Contract workflow runs after a merge to dev.
import { existsSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("..", import.meta.url));
try {
  // Java 版使用 MIT 客户端的请求和运行时解码器校验协议，无需启动另一套 Den 服务。
  if (!existsSync(new URL("../ee/apps/den-api", import.meta.url))) {
    const cwd = fileURLToPath(new URL("../apps/app/", import.meta.url));
    execFileSync("bun", [
      "test",
      "tests/managed-inventory.test.ts",
      "tests/managed-resource-picker.test.tsx",
      "tests/den-library-contract.test.ts",
      "tests/den-tool-approval.test.ts",
      "tests/den-approval-dock.test.tsx",
      "tests/den-org-session.test.ts",
      "tests/knowledge-stream.test.ts",
    ], { cwd, stdio: "inherit" });
  } else {
    execFileSync(process.execPath, ["scripts/den-contract.mjs", "--if-needed"], { cwd: root, stdio: "inherit" });
    execFileSync(process.execPath, ["scripts/api-lint.mjs"], { cwd: root, stdio: "inherit" });
  }
} catch (error) {
  process.exit(typeof error.status === "number" ? error.status : 1);
}
