import { afterEach, beforeEach, describe, expect, spyOn, test } from "bun:test";
import { GlobalRegistrator } from "@happy-dom/global-registrator";
import { readFileSync } from "node:fs";
import { initializeDenBootstrapConfig, normalizeDenResourceSnapshot, setDenBootstrapConfig, writeDenSettings } from "../src/app/lib/den";
import * as sync from "../src/app/cloud/desktop-cloud-sync";
import type { OpenworkServerClient } from "../src/app/lib/openwork-server";

const baseUrl = "https://inventory.example.test";
const fixture = process.env.OPENWORK_TEST_SNAPSHOT
  ? JSON.parse(readFileSync(process.env.OPENWORK_TEST_SNAPSHOT, "utf8"))
  : {
      snapshot: {
        organizationId: "org_a", orgMemberId: "mem_a", teamIds: [], contract: "managed-v1",
        revision: "inv_" + "a".repeat(64),
        resources: { llmProviders: {}, marketplaces: {}, prompts: [], skills: [], knowledgeBases: [{ id: "21", kind: "kb", revision: "1", name: "差旅" }] },
      },
      organization: { organization: { id: "org_a" }, currentMember: { id: "mem_a", userId: "usr_a" } },
    };
const { organizationId, revision, resources } = fixture.snapshot;
const workspaceId = "workspace-test";
const actions: string[] = [];
const openworkClient = {
  async syncDesktopCloud(_id: string, snapshot: unknown) {
    actions.push("local");
    expect(JSON.stringify(snapshot)).not.toMatch(/knowledgeBases|prompts|skills/);
    return { changes: [], state: { entries: {} } };
  },
} as unknown as OpenworkServerClient;

/** 配置当前合成组织，切换后旧响应不得继续使用。 */
function signIn(org: string) {
  writeDenSettings({
    baseUrl, apiBaseUrl: baseUrl, authToken: "fixture", activeOrgId: org,
    activeOrgName: "合成组织", activeOrgSlug: "fixture",
  }, { persistBootstrap: false });
}

beforeEach(async () => {
  GlobalRegistrator.register({ url: "http://localhost:5173/" });
  await initializeDenBootstrapConfig();
  await setDenBootstrapConfig({ baseUrl, apiBaseUrl: baseUrl });
  signIn(organizationId);
  actions.length = 0;
});
afterEach(async () => {
  sync.invalidateManagedInventory?.("signed_out");
  await GlobalRegistrator.unregister();
});

describe("企业知识清单", () => {
  test("保留一项、允许空集、拒绝重复标识、错误协议和错误类型", () => {
    const [item] = resources.knowledgeBases;
    const parse = (knowledgeBases: unknown) => normalizeDenResourceSnapshot({
      ...fixture.snapshot, extra: "ignore", resources: { ...resources, knowledgeBases },
    });
    expect(parse([item])?.resources.knowledgeBases).toEqual([item]);
    expect(parse([])?.resources.knowledgeBases).toEqual([]);
    for (const invalid of [undefined, [item, item], [{ ...item, kind: "prompt" }], [{ ...item, revision: 1 }],
      [{ ...item, id: "0" }], [{ ...item, name: "" }]]) {
      expect(parse(invalid)).toBeNull();
    }
    expect(normalizeDenResourceSnapshot({ ...fixture.snapshot, contract: "managed-v2" })).toBeNull();
    expect(normalizeDenResourceSnapshot({ ...fixture.snapshot, contract: undefined })).toBeNull();
    const local = {
      llmProviders: { provider: "2026-12-20" },
      marketplaces: { market: { lastUpdatedAt: "2026-12-20", plugins: [] } },
    };
    expect(normalizeDenResourceSnapshot({ ...fixture.snapshot, resources: { ...resources, ...local } })?.resources)
      .toMatchObject(local);
  });

  test("版本探测和下载之间更新，旧确认被拒与应用失败都不能继续读", async () => {
    const newer = "inv_" + "d".repeat(64);
    let probe = revision;
    let stale = false;
    const receipts: Array<{ state: string; revision: string; reasonCode?: string }> = [];
    const fetch = spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const path = new URL(String(input)).pathname;
      if (path.endsWith("/v1/org")) return Response.json(fixture.organization);
      if (path.endsWith("/inventory-revision")) return Response.json({ revision: probe });
      if (path.endsWith("/resources")) return Response.json({ ...fixture.snapshot, revision: newer });
      receipts.push(JSON.parse(String(init?.body)));
      return stale ? Response.json({ error: "stale_receipt" }, { status: 409 })
        : Response.json({ revision: newer, confirmedAt: new Date().toISOString() });
    });
    try {
      const refresh = () => sync.refreshDesktopCloudSync({ openworkClient, workspaceId, fresh: true });
      await refresh();
      probe = newer;
      await refresh();
      expect(actions).toEqual(["local"]);
      expect(receipts[0].revision).toEqual(newer);
      sync.invalidateManagedInventory("offline");
      stale = true;
      await refresh().catch(() => null);
      expect(sync.readManagedInventory().snapshot).toBeNull();
      stale = false;
      const broken = { async syncDesktopCloud() { throw Error("local"); } } as unknown as OpenworkServerClient;
      await sync.refreshDesktopCloudSync({ openworkClient: broken, workspaceId }).catch(() => null);
      expect(receipts.at(-1)).toMatchObject({ state: "failed", reasonCode: "apply_failed" });
      expect(sync.readManagedInventory().snapshot).toBeNull();
    } finally {
      fetch.mockRestore();
    }
  });

  test("实际应用后才回执，失败重试只补确认，离线与切换丢弃旧快照", async () => {
    let failing = true;
    let delayed = false;
    let mismatch = false;
    const fetch = spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const path = new URL(String(input)).pathname;
      if (path.endsWith("/v1/org")) return Response.json(fixture.organization);
      if (path.endsWith("/inventory-revision")) return Response.json({ revision });
      expect(new Headers(init?.headers).get("x-work-contract")).toBe("managed-v1");
      if (path.endsWith("/resources")) {
        actions.push("download");
        if (delayed) signIn("org_other");
        return Response.json(mismatch ? { ...fixture.snapshot, orgMemberId: "mem_wrong" } : fixture.snapshot);
      }
      if (path.endsWith("/resources/ack")) {
        const body = JSON.parse(String(init?.body));
        actions.push(body.state);
        expect(body.revision).toBe(revision);
        expect(body.clientSessionId).toBeUndefined();
        if (body.state === "applied") expect(sync.readManagedInventory().snapshot?.revision).toBe(revision);
        return failing ? Response.json({}, { status: 503 }) : Response.json({ revision, confirmedAt: new Date().toISOString() });
      }
      throw new Error("未知请求");
    });
    try {
      const refresh = () => sync.refreshDesktopCloudSync({ openworkClient, workspaceId });
      await refresh();
      expect(sync.readManagedInventory().status).toBe("unconfirmed");
      failing = false;
      await refresh();
      expect(actions).toEqual(["download", "local", "applied", "applied"]);
      expect(sync.readManagedInventory().status).toBe("ready");
      sync.invalidateManagedInventory("offline");
      expect(sync.readManagedInventory().snapshot).toBeNull();
      mismatch = true;
      await refresh().catch(() => null);
      expect(sync.readManagedInventory().status).toBe("error");
      expect(sync.readManagedInventory().snapshot).toBeNull();
      mismatch = false;
      delayed = true;
      await refresh().catch(() => null);
      expect(actions.filter(action => action === "local")).toHaveLength(1);
      expect(sync.readManagedInventory().snapshot).toBeNull();
    } finally {
      fetch.mockRestore();
    }
  });
});

test("受管快照保留指令、模板和技能，只允许逐项唯一且已校验的摘要", () => {
  const base = { id: "res_A", name: "报销模板", version: "1.0", revision: "17", description: "核对差旅", example: "" };
  const variable = { key: "日期", label: "出差日期", type: "date", required: true };
  const template = { ...base, resourceType: "prompt", kind: "template", variables: [variable] };
  const instruction = { ...base, id: "res_B", kind: "instruction" };
  const skill = { ...base, id: "res_C", kind: "skill" };
  const parse = (prompts: unknown, skills: unknown) => normalizeDenResourceSnapshot({
    ...fixture.snapshot, resources: { ...resources, prompts, skills },
  });
  expect(parse([instruction, template], [skill])?.resources).toMatchObject({ prompts: [instruction, template], skills: [skill] });
  for (const bad of [undefined, [skill], [template, template], [{ ...template, revision: 1 }],
    [{ ...template, variables: [variable, variable] }], [{ ...template, variables: undefined }],
    [{ ...template, variables: [{ ...variable, type: "file" }] }], [{ ...template, content: "不应下发" }]]) {
    expect(parse(bad, [])).toBeNull();
  }
  expect(parse([], undefined)).toBeNull();
  expect(parse([template], [{ ...skill, id: template.id }])).toBeNull();
});
