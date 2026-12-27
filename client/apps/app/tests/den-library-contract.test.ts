import { expect, spyOn, test } from "bun:test";
import { createDenClient } from "../src/app/lib/den";
import { isOwnedLibraryPlugin } from "../src/react-app/domains/settings/library-sharing";

const client = createDenClient({ baseUrl: "https://den.example.test", token: "synthetic", requireCompleteInventory: true });

test("资料库按条目类型分开返回旧版个人文本、插件和连接，普通成员无管理权", async () => {
  const personal = { id: "lib_1", name: "记录", itemType: "skill", content: { prompt: "旧文本" } };
  const plugin = { type: "plugin", id: "plg_1", name: "周报", role: "manager", edges: [{ kind: "person" }] };
  const connection = { type: "connection", id: "conn_1", name: "文档", url: "https://docs.example.test", state: "needs_signin" };
  const fetch = spyOn(globalThis, "fetch").mockImplementation(async () => Response.json({ items: [personal, plugin, connection] }));
  try {
    const rows = await client.listMeLibraryItems("org");
    expect(rows.map(item => item.type)).toEqual(["plugin", "connection"]);
    expect(await client.listMeLibraryPlugins("org")).toEqual([{ id: "plg_1", name: "周报", description: null }]);
    expect(await client.listPersonalLibraryEntries("org")).toEqual([personal]);
    const first = rows[0];
    if (first.type !== "plugin") throw new Error("缺少插件");
    expect(isOwnedLibraryPlugin(first)).toBe(true);
    expect(isOwnedLibraryPlugin({ ...first, role: "viewer" })).toBe(false);
    fetch.mockImplementation(async () => Response.json({ items: [{ type: "plugin", name: "丢失主键" }] }));
    await expect(client.listMeLibraryItems("org")).rejects.toMatchObject({ status: 502 });
  } finally {
    fetch.mockRestore();
  }
});

test("个人条目保存保留原始内容，删除按条目编号编码路径", async () => {
  const entry = { itemType: "prompt" as const, name: "周报", content: { text: "总结" } };
  const saved = { ...entry, id: "lib_1" };
  const requests: Request[] = [];
  const fetch = spyOn(globalThis, "fetch").mockImplementation(async (url, init) => {
    const request = new Request(url, init);
    requests.push(request);
    return Response.json(request.method === "DELETE" ? { ok: true } : saved);
  });
  try {
    expect(await client.savePersonalLibraryEntry("org", entry)).toEqual(saved);
    await client.deletePersonalLibraryEntry("org", "lib/1");
    expect(requests.map(request => [request.method, new URL(request.url).pathname])).toEqual([
      ["POST", "/v1/me/library"], ["DELETE", "/v1/me/library/lib%2F1"],
    ]);
    expect(await requests[0].json()).toEqual(entry);
  } finally {
    fetch.mockRestore();
  }
});
