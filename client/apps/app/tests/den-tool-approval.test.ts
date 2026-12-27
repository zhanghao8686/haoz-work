import { expect, spyOn, test } from "bun:test";
import { createDenClient } from "../src/app/lib/den";
import { approvalWords } from "../src/react-app/domains/tool-approvals/tool-approval-words";

const client = createDenClient({ baseUrl: "https://den.example.test", token: "synthetic" });
const call = { sessionId: "session_1", toolName: "export", arguments: { document: 1 } };
const member = {
  id: "tap_1", context: { kind: "chat" as const, label: null, id: null }, runId: null,
  connectionId: "local", connectionName: "工具", toolName: "export", toolTitle: "导出",
  status: "pending" as const, createdAt: "2026-12-27T00:00:00Z", requesterUserId: "member_1", canDecide: false,
};

test("申请人等待审批、管理员确认申请人身份，核销时仍绑定相同调用", async () => {
  const reviewer = { ...member, canDecide: true };
  const responses = [member, { items: [reviewer] }, { ...member, status: "allowed_once" }, { ...member, status: "used" }];
  const paths: string[] = [];
  const fetch = spyOn(globalThis, "fetch").mockImplementation(async (url, init) => {
    paths.push(new URL(String(url)).pathname);
    if (paths.length === 1 || paths.length === 4) expect(JSON.parse(String(init?.body))).toEqual(call);
    return Response.json(responses.shift());
  });
  try {
    const pending = await client.requestToolApproval("org", call);
    expect(pending.canDecide).toBe(false);
    const { items } = await client.listToolApprovals("org");
    expect(items[0]?.canDecide).toBe(true);
    expect(approvalWords(items[0]!).title).toContain("member_1");
    expect(approvalWords(pending).title).not.toEqual(approvalWords(items[0]!).title);
    expect((await client.decideToolApproval("org", pending.id, { decision: "allow_once" })).status).toBe("allowed_once");
    expect((await client.consumeToolApproval("org", pending.id, call)).status).toBe("used");
    expect(paths).toEqual(["/v1/tool-approvals", "/v1/tool-approvals", "/v1/tool-approvals/tap_1/decision", "/v1/tool-approvals/tap_1/consume"]);
  } finally {
    fetch.mockRestore();
  }
});

test("审批响应缺少身份信息、状态不符或返回其他单号时不得误报成功", async () => {
  const responses = [{ items: [{ ...member, canDecide: undefined }] }, member, { ...member, id: "tap_2", status: "denied" }];
  const fetch = spyOn(globalThis, "fetch").mockImplementation(async () => Response.json(responses.shift()));
  try {
    await expect(client.listToolApprovals("org")).rejects.toThrow();
    await expect(client.decideToolApproval("org", member.id, { decision: "deny" })).rejects.toThrow();
    await expect(client.decideToolApproval("org", member.id, { decision: "deny" })).rejects.toThrow();
  } finally {
    fetch.mockRestore();
  }
});
