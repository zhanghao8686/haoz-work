/** @jsxImportSource react */
import * as React from "react";
import { BookOpen, ChevronDown, ChevronRight, FileText, RefreshCw, Search, Send } from "lucide-react";
import { readDenSettings } from "@/app/lib/den";

type ClientKbItem = {
  id: string;
  kbNo: string;
  name: string;
  description?: string | null;
  visibility: string;
  docCount: number;
  updateTime?: string | null;
};

type ClientKbDoc = {
  id: string;
  docNo: string;
  fileName: string;
  fileExt: string;
  chunkCount: number;
};

type CitationHit = {
  rank: number;
  chunkId: string;
  kbName: string;
  fileName: string;
  sectionTitle?: string | null;
  pageNumber?: number | null;
  chunkType?: string;
  question?: string | null;
  content: string;
  finalScore?: number;
};

type QaMessage = {
  id: string;
  role: "user" | "assistant";
  content: string;
  citations?: CitationHit[];
  retrievalMode?: string;
};

export function KnowledgeBaseView() {
  const [loadingKbs, setLoadingKbs] = React.useState(true);
  const [errorMsg, setErrorMsg] = React.useState<string | null>(null);
  const [kbs, setKbs] = React.useState<ClientKbItem[]>([]);
  const [selectedKbId, setSelectedKbId] = React.useState<string>("ALL");
  const [docs, setDocs] = React.useState<ClientKbDoc[]>([]);
  const [loadingDocs, setLoadingDocs] = React.useState(false);

  const [question, setQuestion] = React.useState("");
  const [asking, setAsking] = React.useState(false);
  const [messages, setMessages] = React.useState<QaMessage[]>([]);
  const [expandedCitations, setExpandedCitations] = React.useState<Record<string, boolean>>({});

  const getApiContext = React.useCallback(() => {
    const settings = readDenSettings();
    const baseUrl = (settings.baseUrl || "").replace(/\/+$/, "");
    const token = settings.authToken?.trim() || "";
    return { baseUrl, token };
  }, []);

  const loadAuthorizedKbs = React.useCallback(async () => {
    const { baseUrl, token } = getApiContext();
    if (!baseUrl || !token) {
      setLoadingKbs(false);
      setKbs([]);
      setErrorMsg("请先登录企业组织账号后查看您的企业知识库。");
      return;
    }
    setLoadingKbs(true);
    setErrorMsg(null);
    try {
      const resp = await fetch(`${baseUrl}/v1/kb/list`, {
        headers: { Authorization: `Bearer ${token}` },
      });
      if (!resp.ok) {
        throw new Error(`加载失败 (${resp.status})`);
      }
      const data = (await resp.json()) as { items?: ClientKbItem[] };
      setKbs(Array.isArray(data.items) ? data.items : []);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "加载知识库列表失败");
    } finally {
      setLoadingKbs(false);
    }
  }, [getApiContext]);

  React.useEffect(() => {
    void loadAuthorizedKbs();
  }, [loadAuthorizedKbs]);

  React.useEffect(() => {
    if (selectedKbId === "ALL") {
      setDocs([]);
      return;
    }
    const { baseUrl, token } = getApiContext();
    if (!baseUrl || !token) return;
    setLoadingDocs(true);
    fetch(`${baseUrl}/v1/kb/${selectedKbId}/documents`, {
      headers: { Authorization: `Bearer ${token}` },
    })
      .then((r) => (r.ok ? r.json() : Promise.reject(new Error(`HTTP ${r.status}`))))
      .then((data: { items?: ClientKbDoc[] }) => {
        setDocs(Array.isArray(data.items) ? data.items : []);
      })
      .catch(() => setDocs([]))
      .finally(() => setLoadingDocs(false));
  }, [selectedKbId, getApiContext]);

  const handleAsk = async (e?: React.FormEvent) => {
    e?.preventDefault();
    const q = question.trim();
    if (!q || asking) return;
    const { baseUrl, token } = getApiContext();
    if (!baseUrl || !token) {
      setErrorMsg("请先登录企业组织账号。");
      return;
    }

    const userMsgId = `u_${Date.now()}`;
    const aiMsgId = `a_${Date.now() + 1}`;
    setQuestion("");
    setAsking(true);
    setMessages((prev) => [
      ...prev,
      { id: userMsgId, role: "user", content: q },
      { id: aiMsgId, role: "assistant", content: "", citations: [] },
    ]);

    try {
      const resp = await fetch(`${baseUrl}/v1/kb/ask`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: `Bearer ${token}`,
        },
        body: JSON.stringify({
          question: q,
          kbIds: selectedKbId === "ALL" ? undefined : [selectedKbId],
          topK: 5,
        }),
      });
      if (!resp.ok || !resp.body) {
        throw new Error(`提问失败 (${resp.status})`);
      }

      const reader = resp.body.getReader();
      const decoder = new TextDecoder("utf-8");
      let buffer = "";
      let currentEvent = "";

      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        const lines = buffer.split(/\r?\n/);
        buffer = lines.pop() ?? "";

        for (const rawLine of lines) {
          const line = rawLine.trim();
          if (!line) {
            currentEvent = "";
            continue;
          }
          if (line.startsWith("event:")) {
            currentEvent = line.slice(6).trim();
            continue;
          }
          if (line.startsWith("data:")) {
            const payloadStr = line.slice(5).trim();
            try {
              const payload = JSON.parse(payloadStr) as Record<string, unknown>;
              if (currentEvent === "citations") {
                const hits = Array.isArray(payload.hits) ? (payload.hits as CitationHit[]) : [];
                const mode = typeof payload.retrievalMode === "string" ? payload.retrievalMode : undefined;
                setMessages((prev) =>
                  prev.map((m) => (m.id === aiMsgId ? { ...m, citations: hits, retrievalMode: mode } : m))
                );
                if (hits.length > 0) {
                  setExpandedCitations((prev) => ({ ...prev, [aiMsgId]: true }));
                }
              } else if (currentEvent === "delta" && typeof payload.content === "string") {
                const delta = payload.content;
                setMessages((prev) =>
                  prev.map((m) => (m.id === aiMsgId ? { ...m, content: m.content + delta } : m))
                );
              }
            } catch {
              // ignore non-json SSE lines
            }
          }
        }
      }
    } catch (err) {
      const errText = err instanceof Error ? err.message : "检索问答异常";
      setMessages((prev) =>
        prev.map((m) => (m.id === aiMsgId ? { ...m, content: `请求失败：${errText}` } : m))
      );
    } finally {
      setAsking(false);
    }
  };

  return (
    <div className="flex h-full min-h-0 flex-1 flex-col bg-background text-foreground">
      {/* 顶部栏 */}
      <div className="flex items-center justify-between border-b border-border/60 px-6 py-4">
        <div>
          <h1 className="text-base font-semibold tracking-tight">企业知识库</h1>
          <p className="mt-0.5 text-xs text-muted-foreground">
            仅展示当前账号有权限查看的企业知识库，提问结果自动附带原文出处；平时在普通对话里提问也会通过内置 MCP 自动检索
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadAuthorizedKbs()}
          disabled={loadingKbs}
          className="inline-flex items-center gap-1.5 rounded-md border border-border px-2.5 py-1.5 text-xs hover:bg-muted/60"
        >
          <RefreshCw className={`size-3.5 ${loadingKbs ? "animate-spin" : ""}`} />
          刷新
        </button>
      </div>

      {/* 主体双栏 */}
      <div className="grid min-h-0 flex-1 grid-cols-1 md:grid-cols-[270px_1fr]">
        {/* 左侧：我可查看的知识库 */}
        <div className="flex min-h-0 flex-col border-r border-border/60 p-4">
          <div className="mb-2.5 text-xs font-medium text-muted-foreground">
            我可查看的知识库（{kbs.length}）
          </div>

          {errorMsg ? (
            <div className="rounded-lg border border-border/80 bg-muted/30 p-3 text-xs text-muted-foreground">
              {errorMsg}
            </div>
          ) : loadingKbs ? (
            <div className="py-8 text-center text-xs text-muted-foreground">正在加载知识库...</div>
          ) : kbs.length === 0 ? (
            <div className="rounded-lg border border-dashed border-border p-4 text-center text-xs text-muted-foreground">
              当前没有可查看的知识库，请联系组织管理员开通权限。
            </div>
          ) : (
            <div className="flex min-h-0 flex-1 flex-col gap-1.5 overflow-y-auto">
              <button
                type="button"
                onClick={() => setSelectedKbId("ALL")}
                className={`flex items-center gap-2 rounded-lg border px-3 py-2 text-left text-xs transition ${
                  selectedKbId === "ALL"
                    ? "border-primary/60 bg-primary/10 font-medium text-foreground"
                    : "border-transparent hover:bg-muted/60 text-muted-foreground"
                }`}
              >
                <Search className="size-3.5 shrink-0" />
                <span className="truncate">全部有权限知识库</span>
              </button>

              {kbs.map((kb) => (
                <button
                  key={kb.id}
                  type="button"
                  onClick={() => setSelectedKbId(kb.id)}
                  className={`flex flex-col gap-0.5 rounded-lg border px-3 py-2 text-left transition ${
                    selectedKbId === kb.id
                      ? "border-primary/60 bg-primary/10"
                      : "border-border/50 hover:bg-muted/50"
                  }`}
                >
                  <div className="flex items-center gap-1.5 text-xs font-medium">
                    <BookOpen className="size-3.5 shrink-0 text-primary" />
                    <span className="truncate">{kb.name}</span>
                  </div>
                  <div className="text-[11px] text-muted-foreground">
                    {kb.docCount} 份文档 · {kb.visibility === "restricted" ? "部门/指定权限" : "全员可见"}
                  </div>
                </button>
              ))}

              {selectedKbId !== "ALL" ? (
                <div className="mt-3 border-t border-border/60 pt-3">
                  <div className="mb-1.5 text-[11px] font-medium text-muted-foreground">
                    库内已就绪文档（{docs.length}）
                  </div>
                  {loadingDocs ? (
                    <div className="text-[11px] text-muted-foreground">加载中...</div>
                  ) : docs.length === 0 ? (
                    <div className="text-[11px] text-muted-foreground">暂无已就绪文档</div>
                  ) : (
                    <div className="flex flex-col gap-1">
                      {docs.map((d) => (
                        <div key={d.id} className="flex items-center gap-1.5 truncate text-[11px] text-muted-foreground">
                          <FileText className="size-3 shrink-0" />
                          <span className="truncate">{d.fileName}</span>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              ) : null}
            </div>
          )}
        </div>

        {/* 右侧：知识库问答画布 */}
        <div className="flex min-h-0 flex-col">
          <div className="flex-1 space-y-4 overflow-y-auto p-6">
            {messages.length === 0 ? (
              <div className="flex h-full flex-col items-center justify-center text-center">
                <BookOpen className="mb-3 size-8 text-muted-foreground/60" />
                <div className="text-sm font-medium">向企业知识库直接提问</div>
                <p className="mt-1 max-w-md text-xs text-muted-foreground">
                  例如：“去北京出差酒店每天最多报销多少钱？”或“审批流程需要哪些附件？”，系统将仅在您有权限的知识库中检索并标明出处页码。
                </p>
              </div>
            ) : (
              messages.map((msg) => (
                <div
                  key={msg.id}
                  className={`flex flex-col ${msg.role === "user" ? "items-end" : "items-start"}`}
                >
                  <div
                    className={`max-w-2xl rounded-xl px-4 py-3 text-sm leading-relaxed whitespace-pre-wrap ${
                      msg.role === "user"
                        ? "bg-primary text-primary-foreground"
                        : "border border-border/70 bg-card text-card-foreground"
                    }`}
                  >
                    {msg.content || (msg.role === "assistant" && asking ? "正在检索并整理回答..." : "")}

                    {msg.role === "assistant" && msg.citations && msg.citations.length > 0 ? (
                      <div className="mt-3 border-t border-border/60 pt-2.5">
                        <button
                          type="button"
                          onClick={() =>
                            setExpandedCitations((prev) => ({ ...prev, [msg.id]: !prev[msg.id] }))
                          }
                          className="inline-flex items-center gap-1 text-xs font-medium text-primary hover:underline"
                        >
                          {expandedCitations[msg.id] ? (
                            <ChevronDown className="size-3.5" />
                          ) : (
                            <ChevronRight className="size-3.5" />
                          )}
                          参考来源（{msg.citations.length} 条）
                        </button>

                        {expandedCitations[msg.id] ? (
                          <div className="mt-2 space-y-2">
                            {msg.citations.map((c) => (
                              <div
                                key={c.chunkId}
                                className="rounded-lg border border-border/60 bg-muted/30 p-2.5 text-xs"
                              >
                                <div className="font-medium text-foreground">
                                  [{c.rank}] {c.fileName}
                                  {c.pageNumber ? ` · 第 ${c.pageNumber} 页` : ""}
                                  {c.sectionTitle ? ` · ${c.sectionTitle}` : ""}
                                </div>
                                <div className="mt-1 line-clamp-3 text-muted-foreground">{c.content}</div>
                              </div>
                            ))}
                          </div>
                        ) : null}
                      </div>
                    ) : null}
                  </div>
                </div>
              ))
            )}
          </div>

          <form onSubmit={handleAsk} className="border-t border-border/60 p-4">
            <div className="flex items-center gap-2">
              <input
                type="text"
                value={question}
                onChange={(e) => setQuestion(e.target.value)}
                disabled={asking || kbs.length === 0}
                placeholder={
                  kbs.length === 0
                    ? "当前暂无可用知识库"
                    : "输入关于公司制度、业务规范或产品手册的问题..."
                }
                className="flex-1 rounded-lg border border-border bg-background px-3.5 py-2.5 text-sm outline-none focus:border-primary"
              />
              <button
                type="submit"
                disabled={asking || !question.trim() || kbs.length === 0}
                className="inline-flex items-center gap-1.5 rounded-lg bg-primary px-4 py-2.5 text-sm font-medium text-primary-foreground disabled:opacity-50"
              >
                <Send className="size-3.5" />
                发送
              </button>
            </div>
          </form>
        </div>
      </div>
    </div>
  );
}
