import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { test } from "node:test";

const workflows = new URL("../.github/workflows/", import.meta.url);

test("员工端不恢复上游数据库迁移或远程 DDL 开关", () => {
  const files = readdirSync(workflows).filter((file) => /\.ya?ml$/.test(file));
  assert.ok(files.includes("quick-check.yml"));
  for (const file of files) {
    assert.doesNotMatch(file, /^den-db-(?:check|migrate|migration-test)\.ya?ml$/);
    const source = readFileSync(new URL(file, workflows), "utf8");
    assert.doesNotMatch(source, /\bpscale\s+branch\s+safe-migrations\b|\bPLANETSCALE_(?:DATABASE|ORG)\b/i, file);
  }
});
