import { expect, test } from "bun:test";
import { resolvePosthogKey } from "../src/app/lib/analytics-key";

test("遥测只读取显式配置，不回退到上游项目", () => {
  for (const raw of [undefined, null, 0, "   "]) {
    expect(resolvePosthogKey(raw).length).toBe(0);
  }
  expect(resolvePosthogKey("  smoke  ")).toBe("smoke");
});
