/** @jsxImportSource react */
import { GlobalRegistrator } from "@happy-dom/global-registrator";
import { afterAll, afterEach, beforeEach, expect, spyOn, test } from "bun:test";
import { act, StrictMode } from "react";
import type { Root } from "react-dom/client";
import type { DenManagedResourceSnapshot } from "../src/app/lib/den-types";
import type { ResourceChoice } from "../src/react-app/domains/session/knowledge/managed-resource-picker";

const ownedDom = !GlobalRegistrator.isRegistered && typeof document === "undefined";
if (ownedDom) GlobalRegistrator.register({ url: "http://localhost/" });
const previousAct = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", true);
const { createRoot } = await import("react-dom/client");
const inventory = await import("../src/app/cloud/desktop-cloud-sync");
const { ManagedResourcePicker } = await import("../src/react-app/domains/session/knowledge/managed-resource-picker");

const skill = { id: "skill_a", kind: "skill", name: "材料核对", revision: "1", version: "1.0", description: "核对", example: "" } as const;
const template = { ...skill, id: "template_a", kind: "template" as const, name: "材料清单", variables: [] };
const snapshot: DenManagedResourceSnapshot = {
  contract: "managed-v1", organizationId: "org_a", orgMemberId: "member_a", revision: "inv_" + "a".repeat(64), teamIds: [],
  resources: { skills: [skill], prompts: [template], knowledgeBases: [], llmProviders: {}, marketplaces: {} },
};
const container = document.createElement("div");
const currentInventory = spyOn(inventory, "readManagedInventory");
let root: Root;
const applied: ResourceChoice[] = [];

beforeEach(() => {
  currentInventory.mockReturnValue({ status: "ready", snapshot });
  document.body.append(container);
  root = createRoot(container);
  applied.length = 0;
});

afterEach(async () => {
  await act(async () => root.unmount());
  container.remove();
});

afterAll(async () => {
  currentInventory.mockRestore();
  Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", previousAct);
  if (ownedDom) await GlobalRegistrator.unregister();
});

/** 按员工端入口启用严格模式，实际挂载弹窗和触发器。 */
async function renderPicker(kind: ResourceChoice["kind"], refresh: () => Promise<void>) {
  await act(async () => root.render(
    <StrictMode>
      <ManagedResourcePicker kind={kind} snapshot={snapshot} refresh={refresh} disabled={false}
        merge={false} supplement="" apply={choice => applied.push(choice)} />
    </StrictMode>,
  ));
}

/** 在真实弹窗或触发器中点击按钮。 */
async function clickButton(name: string) {
  const button = [...document.querySelectorAll("button")].find(node => (node.getAttribute("aria-label") ?? node.textContent) === name);
  if (!button) throw new Error(`未找到按钮：${name}`);
  await act(async () => button.click());
}

for (const [item, label] of [[skill, "技能"], [template, "模板"]] as const) {
  test(`严格模式下首次打开${label}，清单核验完成后显示可选条目`, async () => {
    const refresh = Promise.withResolvers<void>();
    await renderPicker(item.kind, () => refresh.promise);
    await clickButton(label);
    expect(document.querySelectorAll('[aria-label="正在核验企业资源"]').length).toBe(1);
    await act(async () => refresh.resolve());
    expect(document.querySelectorAll('[aria-label="正在核验企业资源"]').length).toBe(0);
    expect(document.querySelector('[role="dialog"]')?.textContent).toContain(item.name);
  });
}

test("快速重开时，先前的核验返回不能提前展示新一轮的清单", async () => {
  const first = Promise.withResolvers<void>();
  const second = Promise.withResolvers<void>();
  let calls = 0;
  await renderPicker("skill", () => ++calls === 1 ? first.promise : second.promise);
  await clickButton("技能");
  await clickButton("Close");
  await clickButton("技能");
  expect(calls).toBe(2);
  await act(async () => first.resolve());
  expect(document.querySelectorAll('[aria-label="正在核验企业资源"]').length).toBe(1);
  expect(document.querySelector('[role="dialog"]')?.textContent).not.toContain(skill.name);
  await act(async () => second.resolve());
  expect(document.querySelector('[role="dialog"]')?.textContent).toContain(skill.name);
});

test("关闭弹窗会取消详情，再次打开后只使用本次响应", async () => {
  const delayed = Promise.withResolvers<Response>();
  let firstSignal: AbortSignal | undefined;
  const detail = { ...skill, body: "说明", steps: ["检查票据"] };
  const fetch = spyOn(globalThis, "fetch").mockImplementation(async (_, init) => {
    if (firstSignal) return Response.json(detail);
    firstSignal = init?.signal ?? undefined;
    return delayed.promise;
  });
  try {
    await renderPicker("skill", async () => {});
    await clickButton("技能");
    await clickButton(skill.name);
    expect(firstSignal?.aborted).toBe(false);
    await clickButton("Close");
    expect(firstSignal?.aborted).toBe(true);
    await clickButton("技能");
    await clickButton(skill.name);
    expect(document.body.textContent).toContain("检查票据");
    await act(async () => delayed.resolve(Response.json({ ...detail, steps: ["过期步骤"] })));
    expect(document.body.textContent).not.toContain("过期步骤");
    await clickButton("选用技能");
    expect(applied).toEqual([{
      kind: "skill",
      value: { id: skill.id, revision: skill.revision, name: skill.name, version: skill.version },
    }]);
  } finally {
    delayed.resolve(Response.json(detail));
    fetch.mockRestore();
  }
});

test("授权清单卸载时取消在途详情", async () => {
  const delayed = Promise.withResolvers<Response>();
  let signal: AbortSignal | null | undefined;
  const fetch = spyOn(globalThis, "fetch").mockImplementation(async (_, init) => {
    signal = init?.signal;
    return delayed.promise;
  });
  try {
    await renderPicker("skill", async () => {});
    await clickButton("技能");
    await clickButton(skill.name);
    expect(signal?.aborted).toBe(false);
    await act(async () => root.render(null));
    expect(signal?.aborted).toBe(true);
  } finally {
    delayed.resolve(Response.json({ ...skill, body: "说明", steps: ["检查票据"] }));
    fetch.mockRestore();
  }
});
