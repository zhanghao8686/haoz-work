import assert from "node:assert/strict";
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { fixtureDirectory } from "../evals/fixture-directory.ts";

test("历史评测默认拒绝服务启动，不能回退到仓库或越过夹具根目录", () => {
  for (const root of ["", "relative", fileURLToPath(new URL("../apps", import.meta.url))]) {
    assert.throws(() => fixtureDirectory("app", root));
  }
  assert.throws(() => fixtureDirectory("../app", tmpdir()));
});

test("只有含清单的独立夹具可以作为测试服务目录", (t) => {
  const root = mkdtempSync(join(tmpdir(), "haoz-fixture-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  mkdirSync(join(root, "sample"));
  assert.throws(() => fixtureDirectory("sample", root));
  writeFileSync(join(root, "sample", "package.json"), "{}");
  assert.ok(fixtureDirectory("sample", root).endsWith("sample"));
});
