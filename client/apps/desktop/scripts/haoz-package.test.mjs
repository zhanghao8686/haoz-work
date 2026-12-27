import assert from "node:assert/strict";
import { copyFileSync, mkdirSync, mkdtempSync, readdirSync, rmSync, statSync } from "node:fs";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { createPackage, listPackage } from "@electron/asar";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

const desktop = fileURLToPath(new URL("../", import.meta.url)).replace(/[\\/]$/, "");
const builder = createRequire(createRequire(import.meta.url).resolve("electron-builder"));
const { getConfig } = builder("app-builder-lib/out/util/config/config");
const { getMainFileMatchers } = builder("app-builder-lib/out/fileMatcher");

/** 模拟打包器逐级过滤目录，检查实际合并的包含和排除规则。 */
function includedFiles(directory, accept) {
  return readdirSync(directory).flatMap(name => {
    const file = path.join(directory, name);
    const stat = statSync(file);
    if (!accept(file, stat)) return [];
    return stat.isDirectory() ? includedFiles(file, accept) : [path.relative(desktop, file)];
  });
}

/** 将真实过滤结果写入独立 ASAR，核对归档后清单，避免仅匹配配置文本。 */
async function checkArchive(files) {
  const root = mkdtempSync(path.join(tmpdir(), "haoz-asar-"));
  try {
    const stage = path.join(root, "stage");
    for (const file of files) {
      const dest = path.join(stage, file);
      mkdirSync(path.dirname(dest), { recursive: true });
      copyFileSync(path.join(desktop, file), dest);
    }
    const archive = path.join(root, "app.asar");
    await createPackage(stage, archive);
    const entries = listPackage(archive).map(item => item.replaceAll("\\", "/").replace(/^\//, ""));
    assert.ok(entries.includes("electron/main.mjs"));
    assert.deepEqual(entries.filter(item => /\/testdata(?:\/|$)|\.(test|spec)\.|[.](?:pem|key|pfx|p12|der)$/i.test(item)), []);
    for (const file of files) assert.ok(entries.includes(file.replaceAll("\\", "/")), file);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

for (const flavor of ["haoz", "enterprise"]) {
  const config = await getConfig(desktop, path.join(desktop, "electron-builder." + flavor + ".yml"), null);
  for (const os of ["mac", "win", "linux"]) {
    test(flavor + " " + os + " 禁用公共发布并剔除测试代码、证书和私钥", async () => {
      assert.equal(config.publish, null);
      for (const target of ["legal/LICENSE", "legal/THIRD_PARTY_NOTICES.md", "legal/licenses"]) {
        const resource = config.extraResources.find(item => item.to === target);
        assert.ok(resource && statSync(path.resolve(desktop, resource.from)), target);
      }
      assert.equal(config.extraMetadata.openworkDistribution, "enterprise");
      if (flavor === "haoz") assert.equal(config.appId, "com.haoz.work");
      const info = { projectDir: desktop, buildResourcesDir: "build", config, debugLogger: { isEnabled: false } };
      const matchers = getMainFileMatchers(desktop, path.join(desktop, "dest"), name => name,
        config[os] ?? {}, { info }, path.join(desktop, "dist-electron"), false);
      const files = matchers.filter(m => m.from === desktop)
        .flatMap(m => includedFiles(path.join(desktop, "electron"), m.createFilter()));
      assert.ok(files.includes(path.join("electron", "main.mjs")));
      assert.deepEqual(files.filter(name => /[/\\]testdata[/\\]|\.(test|spec)\.|\.((key\.)?pem|p12|pfx|der|key)$/i.test(name)), []);
      await checkArchive(files);
    });
  }
}
