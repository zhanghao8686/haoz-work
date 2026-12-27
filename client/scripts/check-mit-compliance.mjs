#!/usr/bin/env node
import { spawnSync } from "node:child_process";
import { existsSync, lstatSync, readdirSync, readFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const script = fileURLToPath(import.meta.url);
const defaults = new Map([
  ["apps/app/src/app/lib/analytics.ts", "us.i.posthog.com"],
  ["apps/app/src/app/lib/feedback.ts", "openworklabs.com/feedback"],
  ["apps/app/src/app/constants.ts", "api.app.openworklabs.com/mcp/agent"],
]);

// 源码归档没有自己的 Git 元数据，也可能解压在另一个仓库中。
function* sourceFiles(root, relative = "") {
  for (const entry of readdirSync(join(root, relative), { withFileTypes: true })) {
    const name = relative ? relative + "/" + entry.name : entry.name;
    if (entry.isFile()) yield name;
    if (entry.isDirectory() && ![".git", "node_modules", "dist", "dist-electron", ".turbo", ".next", ".electron-runtime"].includes(entry.name)) {
      yield* sourceFiles(root, name);
    }
  }
}

// 有索引时连同隐藏路径、未忽略的新文件一起查，不受后缀和目录白名单限制。
function files(root) {
  const git = spawnSync("git", ["ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "."],
    { cwd: root, encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
  if (git.error && git.error.code !== "ENOENT") throw git.error;
  const names = git.stdout?.split("\0").filter(Boolean) ?? [];
  return git.status === 0 && names.includes("pnpm-workspace.yaml") ? names : sourceFiles(root);
}

// 只记录相对路径，不把命中的脚本内容、密钥等带入 CI 日志。
export function checkClient(root) {
  const errors = [];
  for (const name of ["ee", "LICENSES/LicenseRef-OpenWork-EE.txt"]) {
    if (lstatSync(join(root, name), { throwIfNoEntry: false })) errors.push("禁止的路径 " + name);
  }
  if (!existsSync(join(root, "pnpm-workspace.yaml"))) errors.push("缺少 pnpm-workspace.yaml");
  for (const name of files(root)) {
    const path = join(root, name);
    if (!lstatSync(path, { throwIfNoEntry: false })?.isFile()) continue;
    const data = readFileSync(path);
    if (data.includes(0)) continue;
    const content = data.toString("utf8");
    if (/@openwork[-]ee\b/i.test(content)) errors.push("禁用的包作用域 " + name);
    if (name === "pnpm-workspace.yaml" && /\bee\/(?:apps|packages|\*)/.test(content)) errors.push("禁用的工作区 " + name);
    if (defaults.has(name) && content.includes(defaults.get(name))) errors.push("上游默认地址 " + name);
  }
  return errors;
}

if (process.argv[1] && resolve(process.argv[1]) === script) {
  const errors = checkClient(fileURLToPath(new URL("../", import.meta.url)));
  if (errors.length) {
    console.error("[MIT 边界检查失败]\n" + errors.join("\n"));
    process.exitCode = 1;
  } else {
    console.log("[MIT 边界检查通过] 客户端目录、工作区、包作用域和三处外联默认值已检查。");
  }
}
