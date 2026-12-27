/** @jsxImportSource react */
import { GlobalRegistrator } from "@happy-dom/global-registrator";
import { expect, spyOn, test } from "bun:test";
import { act } from "react";
import type { ToolApproval } from "@openwork/types/den/tool-permissions";
import { createDenClient } from "../src/app/lib/den";

const item: ToolApproval = {
  id: "tap_request", status: "pending", context: { kind: "chat", label: null, id: null },
  connectionId: "local", connectionName: "组织工具", runId: null, toolName: "export", toolTitle: "导出",
  createdAt: "2026-12-27T01:00:00Z", requesterUserId: "member_1", canDecide: false,
};

/** 用真实审批组件和缓存验证权限，网络只返回此测试的合成审批单。 */
test("员工只能查看，管理员批准一次后不能自动接续自己的聊天", async () => {
  const ownedDom = typeof window === "undefined";
  if (ownedDom) GlobalRegistrator.register({ url: "http://localhost/" });
  const previousAct = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
  Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", true);
  const { createRoot } = await import("react-dom/client");
  const { QueryClient, QueryClientProvider } = await import("@tanstack/react-query");
  const { approvalsKey, ChatApprovalDock } = await import("../src/react-app/domains/tool-approvals/tool-approvals-stack");
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  const denBaseUrl = "https://den.example.test";
  const client = createDenClient({ baseUrl: denBaseUrl, token: "synthetic" });
  const member = { client, denBaseUrl, organizationId: "organization", principal: "member_1" };
  const admin = { ...member, principal: "owner" };
  let continued = 0;
  let decisions = 0;
  const fetch = spyOn(globalThis, "fetch").mockImplementation(async (url, init) => {
    if (init?.method === "POST") {
      expect(String(url)).toEndWith("/tool-approvals/tap_request/decision");
      expect(JSON.parse(String(init.body))).toEqual({ decision: "allow_once" });
      decisions++;
      return Response.json({ ...item, status: "allowed_once" });
    }
    return Response.json({ items: [] });
  });
  /** 切换账号时复用同一缓存，防止旧身份的审批按钮泄漏。 */
  const render = async (scope: typeof member) => {
    await act(async () => root.render(
      <QueryClientProvider client={queryClient}>
        <ChatApprovalDock scope={scope} completedAt={0} onAllowed={() => { continued++; }} />
      </QueryClientProvider>,
    ));
  };
  try {
    queryClient.setQueryData(approvalsKey(member), { items: [item] });
    queryClient.setQueryData(approvalsKey(admin), { items: [{ ...item, canDecide: true }] });
    await render(member);
    expect(container.textContent).toContain("导出");
    expect(container.querySelector("button")).toBeNull();
    await render(admin);
    expect(container.textContent).toContain("member_1");
    expect(container.querySelectorAll("button")).toHaveLength(2);
    expect(container.querySelector('[data-tool-approval-decision="deny"]')).not.toBeNull();
    const allow = container.querySelector<HTMLButtonElement>('[data-tool-approval-decision="allow_once"]');
    expect(allow).not.toBeNull();
    await act(async () => allow?.click());
    for (let i = 0; i < 20 && container.querySelector("button"); i++) {
      await act(async () => { await Bun.sleep(5); });
    }
    expect(decisions).toBe(1);
    expect(continued).toBe(0);
    expect(container.querySelector("[data-tool-approval]")).toBeNull();
  } finally {
    await act(async () => root.unmount());
    queryClient.clear();
    container.remove();
    fetch.mockRestore();
    Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", previousAct);
    if (ownedDom) await GlobalRegistrator.unregister();
  }
});
