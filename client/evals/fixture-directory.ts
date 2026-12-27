import { isAbsolute, join, relative, resolve, sep } from "node:path";
import { realpathSync, statSync } from "node:fs";
import { fileURLToPath } from "node:url";

const workspace = realpathSync(fileURLToPath(new URL("../", import.meta.url)));

// 旧评测可显式提供独立的模拟服务。默认不安装、不下载，也不向本仓查找缺失服务。
export function fixtureDirectory(service: string, root = process.env.OPENWORK_EVAL_FIXTURES): string {
  if (!root || !isAbsolute(root) || !/^[a-z][a-z0-9-]*$/.test(service)) {
    throw new Error("This test needs an external service fixture under OPENWORK_EVAL_FIXTURES.");
  }
  const directory = realpathSync(resolve(root, service));
  if (relative(realpathSync(root), directory) !== service || !relative(workspace, directory).startsWith(".." + sep) ||
      !statSync(join(directory, "package.json"), { throwIfNoEntry: false })?.isFile()) {
    throw new Error("Use a standalone test fixture outside the client workspace.");
  }
  return directory;
}
