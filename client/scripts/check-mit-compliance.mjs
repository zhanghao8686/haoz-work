#!/usr/bin/env node
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const clientRoot = path.resolve(__dirname, "..");

const errors = [];

// 1. 禁止存在 ee/ 目录或 EE 许可文件
for (const forbidden of ["ee", "LICENSES/LicenseRef-OpenWork-EE.txt"]) {
  if (fs.existsSync(path.join(clientRoot, forbidden))) {
    errors.push(`发现禁止存在的 EE 路径: ${forbidden}`);
  }
}

// 2. pnpm-workspace.yaml 禁止包含 ee/
const workspaceYaml = fs.readFileSync(path.join(clientRoot, "pnpm-workspace.yaml"), "utf8");
if (/ee\/(apps|packages)/.test(workspaceYaml)) {
  errors.push("pnpm-workspace.yaml 仍包含 ee/ 工作区条目");
}

// 3. 递归扫描 apps/ 与 packages/，禁止引用 @openwork-ee/
function scanDir(dir) {
  if (!fs.existsSync(dir)) return;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === "node_modules" || entry.name === "dist" || entry.name === ".git") continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      scanDir(full);
    } else if (/\.(ts|tsx|js|mjs|cjs|json)$/.test(entry.name)) {
      const content = fs.readFileSync(full, "utf8");
      if (content.includes("@openwork-ee/")) {
        errors.push(`源码存在 @openwork-ee/ 引用: ${path.relative(clientRoot, full)}`);
      }
    }
  }
}

scanDir(path.join(clientRoot, "apps"));
scanDir(path.join(clientRoot, "packages"));

// 4. 禁止在核心客户端配置中残留默认官方后端与遥测外联地址
const forbiddenDefaults = [
  ["apps/app/src/app/lib/analytics.ts", "us.i.posthog.com"],
  ["apps/app/src/app/lib/feedback.ts", "openworklabs.com/feedback"],
  ["apps/app/src/app/constants.ts", "api.app.openworklabs.com/mcp/agent"],
];
for (const [relPath, needle] of forbiddenDefaults) {
  const abs = path.join(clientRoot, relPath);
  if (fs.existsSync(abs) && fs.readFileSync(abs, "utf8").includes(needle)) {
    errors.push(`发现禁止残留的官方外联默认地址 (${needle}): ${relPath}`);
  }
}

if (errors.length > 0) {
  console.error("[MIT 合规检查失败]");
  for (const err of errors) console.error(" -", err);
  process.exit(1);
}

console.log("[MIT 合规检查通过] 无 ee/ 目录、无 pnpm-workspace ee 引用、零 @openwork-ee/ 引用、零官方遥测与默认外联地址。");
