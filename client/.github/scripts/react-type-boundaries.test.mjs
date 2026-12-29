import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { test } from "node:test";

const root = new URL("../../", import.meta.url);
const read = (path) => readFileSync(new URL(path, root), "utf8");
const major = (version) => /^[~^]?(\d+)\./.exec(version)?.[1];

test("workspace React and React DOM types use the same major", () => {
  const required = new Set(["apps/app", "packages/documents", "packages/mcp-apps"]);
  for (const parent of ["apps", "packages"]) {
    for (const entry of readdirSync(new URL(`${parent}/`, root), { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      let manifest;
      try { manifest = JSON.parse(read(`${parent}/${entry.name}/package.json`)); }
      catch (error) { if (error.code === "ENOENT") continue; throw error; }
      const dependencies = { ...manifest.dependencies, ...manifest.devDependencies };
      if (!dependencies["@types/react-dom"]) continue;
      assert.ok(major(dependencies["@types/react"]), `${manifest.name} declares its React types`);
      assert.equal(major(dependencies["@types/react-dom"]), major(dependencies["@types/react"]), manifest.name);
      required.delete(`${parent}/${entry.name}`);
    }
  }
  assert.deepEqual([...required], [], "存在缺少 React DOM 类型的工作区");
});

test("locked React DOM type snapshots never bind to a different React major", () => {
  const snapshots = [...read("pnpm-lock.yaml").matchAll(/^  '@types\/react-dom@(\d+)\.[^\n]*\(@types\/react@(\d+)\.[^\n]*\)':/gm)];
  const declared = [...read("pnpm-lock.yaml").matchAll(/^  '@types\/react-dom@(\d+)\.[^'(]+':/gm)];
  assert.ok(declared.length > 0, "锁文件应包含 React DOM 类型");
  assert.deepEqual(new Set(snapshots.map(([, version]) => version)), new Set(declared.map(([, version]) => version)));
  for (const [snapshot, dom, react] of snapshots) assert.equal(dom, react, snapshot.trim());
});
