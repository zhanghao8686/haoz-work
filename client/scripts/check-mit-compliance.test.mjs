
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync, readFileSync, symlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { checkClient } from "./check-mit-compliance.mjs";

const root = fileURLToPath(new URL("../", import.meta.url));
const fixture = ["@openwork", "ee/forbidden"].join("-");

// 同一组反例覆盖 Git 工作树和没有 .git 的源码包。
for (const hasGit of [true, false]) {
  test("拒绝根脚本、构建输入和文档中误引的包，Git 环境 " + hasGit, (t) => {
    const dir = mkdtempSync(join(tmpdir(), "haoz-mit-"));
    t.after(() => rmSync(dir, { recursive: true, force: true }));
    if (hasGit) execFileSync("git", ["init", "-q"], { cwd: dir });
    writeFileSync(join(dir, "pnpm-workspace.yaml"), "packages: [apps/*]");
    const paths = ["package.json", ".github/workflows/check.yml", "packaging/Dockerfile", "pnpm-lock.yaml", "scripts/ci.sh", "docs/help.md", "apps/web/main.ts"];
    for (const file of paths) {
      mkdirSync(dirname(join(dir, file)), { recursive: true });
      writeFileSync(join(dir, file), JSON.stringify({ scripts: { bad: "pnpm --filter " + fixture + " build" } }));
    }
    if (hasGit) execFileSync("git", ["add", "package.json"], { cwd: dir });
    const errors = checkClient(dir);
    assert.equal(errors.length, paths.length);
    for (const file of paths) assert.ok(errors.some((error) => error.endsWith(file)), file);
    assert.ok(!errors.join("").includes(fixture));
  });
}

test("目录、工作区和官方外联默认值分别受检，跳过依赖和外部符号链接", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "haoz-mit-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  mkdirSync(join(dir, "node_modules"));
  writeFileSync(join(dir, "node_modules/fixture"), fixture);
  symlinkSync(join(dir, "node_modules/fixture"), join(dir, "link"));
  writeFileSync(join(dir, "pnpm-workspace.yaml"), "packages: [apps/*]");
  assert.deepEqual(checkClient(dir), []);
  mkdirSync(join(dir, "ee"));
  mkdirSync(join(dir, "apps/app/src/app/lib"), { recursive: true });
  writeFileSync(join(dir, "apps/app/src/app/lib/analytics.ts"), "us.i.posthog.com");
  writeFileSync(join(dir, "pnpm-workspace.yaml"), "packages: [ee/apps/*]");
  assert.equal(checkClient(dir).length, 3);
});

test("实际客户端完整通过，Web 入口指向工作区内可用命令", () => {
  const result = spawnSync(process.execPath, ["scripts/check-mit-compliance.mjs"], { cwd: root, encoding: "utf8" });
  assert.equal(result.status, 0, result.stderr);
  const readScripts = (name) => JSON.parse(readFileSync(join(root, name), "utf8")).scripts;
  for (const [entry, command] of [["dev:web", "dev:web"], ["build:web", "build"]]) {
    assert.equal(readScripts("package.json")[entry], "pnpm --filter @openwork/app " + command);
    assert.ok(readScripts("apps/app/package.json")[command]);
  }
});
