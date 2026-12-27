#!/usr/bin/env node
// 用客户端请求和运行时解码器校验 Java 服务契约，不依赖另一套服务和数据库。
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

try {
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
} catch (error) {
  process.exit(typeof error.status === "number" ? error.status : 1);
}
