/** @jsxImportSource react */
import * as React from "react";
import { ArrowUpRight, BookOpen, FileText, RefreshCw, Search, WifiOff, X } from "lucide-react";
import type { useManagedInventory } from "../cloud/use-managed-inventory";
import { readManagedInventory } from "@/app/cloud/desktop-cloud-sync";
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
  fileSize?: number;
  chunkCount: number;
  createTime?: string | null;
};

type SearchHit = {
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

type KnowledgeViewProps = ReturnType<typeof useManagedInventory> & { onAskInMainChat?: (prompt: string) => void };

/** 清单失效时卸载目录及所有旧查询，恢复后按新修订重新取数。 */
export function KnowledgeBaseView(props: KnowledgeViewProps) {
  const { status, snapshot } = props.inventory;
  if (!snapshot) {
    const messages = {
      offline: "离线中，企业资料暂不可用。联网后将重新核验资料范围。",
      signed_out: "请登录企业账号并连接工作区。",
      checking: "正在核验资料范围…",
      denied: "当前账号无法访问企业资料，请重新登录。",
      incompatible: "企业服务与客户端版本不兼容，请联系管理员升级。",
      error: "企业资料核验失败，请重新同步。",
    };
    return (
      <div role="status" className="flex w-full flex-wrap items-center gap-2 self-start bg-amber-50 px-5 py-3 text-sm text-amber-800 dark:bg-amber-950 dark:text-amber-200">
        {status === "offline" && <WifiOff className="size-4" />}
        <span className="min-w-0 flex-1">{messages[status]}</span>
        {status !== "checking" && <button className="font-medium hover:underline" onClick={props.refresh} type="button">
          {status === "offline" ? "重新连接" : "重新核验"}
        </button>}
      </div>
    );
  }
  return <AuthorizedKnowledgeView key={snapshot.revision} {...props} />;
}

/** 仅在本次同步确认的范围内展示资料。 */
function AuthorizedKnowledgeView(props: KnowledgeViewProps) {
  const snapshot = props.inventory.snapshot;
  const [loadingKbs, setLoadingKbs] = React.useState(true);
  const [errorMsg, setErrorMsg] = React.useState<string | null>(null);
  const [kbs, setKbs] = React.useState<ClientKbItem[]>([]);
  const [selectedKbId, setSelectedKbId] = React.useState<string>("ALL");

  const [docs, setDocs] = React.useState<ClientKbDoc[]>([]);
  const [loadingDocs, setLoadingDocs] = React.useState(false);

  const [searchQuery, setSearchQuery] = React.useState("");
  const [searching, setSearching] = React.useState(false);
  const [hasSearched, setHasSearched] = React.useState(false);
  const [hits, setHits] = React.useState<SearchHit[]>([]);
  const [graphPaths, setGraphPaths] = React.useState<string[]>([]);

  const getApiContext = React.useCallback(() => {
    const settings = readDenSettings();
    const baseUrl = (settings.apiBaseUrl || settings.baseUrl || "").replace(/\/+$/, "");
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
      const list = Array.isArray(data.items) ? data.items : [];
      const allowed = new Set(snapshot?.resources.knowledgeBases.map(item => item.id));
      setKbs(list.filter(item => allowed.has(String(item.id))));
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "加载知识库列表失败");
    } finally {
      setLoadingKbs(false);
    }
  }, [getApiContext, snapshot]);

  React.useEffect(() => {
    void loadAuthorizedKbs();
  }, [loadAuthorizedKbs]);

  React.useEffect(() => {
    const { baseUrl, token } = getApiContext();
    if (!baseUrl || !token || kbs.length === 0) {
      setDocs([]);
      return;
    }
    const targetIds = selectedKbId === "ALL" ? kbs.map((k) => k.id) : [selectedKbId];
    setLoadingDocs(true);
    Promise.all(
      targetIds.map((id) =>
        fetch(`${baseUrl}/v1/kb/${id}/documents`, {
          headers: { Authorization: `Bearer ${token}` },
        })
          .then((r) => (r.ok ? r.json() : { items: [] }))
          .then((d: { items?: ClientKbDoc[] }) => (Array.isArray(d.items) ? d.items : []))
          .catch(() => [])
      )
    )
      .then((groups) => setDocs(groups.flat()))
      .finally(() => setLoadingDocs(false));
  }, [selectedKbId, kbs, getApiContext]);

  const handleSearch = async (e?: React.FormEvent) => {
    e?.preventDefault();
    const q = searchQuery.trim();
    if (!q) {
      setHasSearched(false);
      setHits([]);
      setGraphPaths([]);
      return;
    }
    const { baseUrl, token } = getApiContext();
    if (!baseUrl || !token) return;
    setSearching(true);
    setHasSearched(true);
    try {
      const resp = await fetch(`${baseUrl}/v1/kb/search`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: `Bearer ${token}`,
        },
        body: JSON.stringify({
          query: q,
          kbIds: selectedKbId === "ALL" ? undefined : [selectedKbId],
          topK: 8,
        }),
      });
      if (!resp.ok) {
        throw new Error(`检索失败 (${resp.status})`);
      }
      const data = (await resp.json()) as { hits?: SearchHit[]; graphPaths?: string[] };
      setHits(Array.isArray(data.hits) ? data.hits : []);
      setGraphPaths(Array.isArray(data.graphPaths) ? data.graphPaths : []);
    } catch {
      setHits([]);
      setGraphPaths([]);
    } finally {
      setSearching(false);
    }
  };

  const clearSearch = () => {
    setSearchQuery("");
    setHasSearched(false);
    setHits([]);
    setGraphPaths([]);
  };

  const triggerMainChat = (customPrompt?: string) => {
    if (!props.onAskInMainChat) return;
    const selectedKb = kbs.find((k) => k.id === selectedKbId);
    const kbLabel = selectedKb ? selectedKb.name : "企业知识库";
    const prompt =
      customPrompt ||
      (searchQuery.trim()
        ? `请结合「${kbLabel}」帮我解答：${searchQuery.trim()}`
        : `请结合「${kbLabel}」帮我解答问题：`);
    props.onAskInMainChat(prompt);
  };

  const formatBytes = (size?: number) => {
    if (!size) return "";
    if (size < 1024) return `${size} B`;
    if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
    return `${(size / 1024 / 1024).toFixed(2)} MB`;
  };

  return (
    <div className="flex h-full min-h-0 flex-1 flex-col bg-background text-foreground">
      {/* 顶部栏 */}
      <div className="flex items-center justify-between border-b border-border/60 px-6 py-4">
        <div>
          <h1 className="text-base font-semibold tracking-tight">企业知识库</h1>
          {props.inventory.status === "unconfirmed" && <p role="status" className="mt-1 text-xs text-muted-foreground">已应用，等待服务端确认</p>}
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={async () => {
              await props.refresh();
              if (snapshot && snapshot === readManagedInventory().snapshot) await loadAuthorizedKbs();
            }}
            disabled={loadingKbs}
            className="inline-flex items-center gap-1.5 rounded-md border border-border px-2.5 py-1.5 text-xs hover:bg-muted/60"
          >
            <RefreshCw className={`size-3.5 ${loadingKbs ? "animate-spin" : ""}`} />
            刷新
          </button>
          {props.onAskInMainChat ? (
            <button
              type="button"
              disabled={kbs.length === 0}
              onClick={() => triggerMainChat()}
              className="inline-flex items-center gap-1 rounded-md bg-primary px-3 py-1.5 text-xs font-medium text-primary-foreground disabled:opacity-50"
            >
              在主对话中提问
              <ArrowUpRight className="size-3.5" />
            </button>
          ) : null}
        </div>
      </div>

      {/* 主体双栏 */}
      <div className="grid min-h-0 flex-1 grid-cols-1 md:grid-cols-[260px_1fr]">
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
                    {kb.docCount} 份文档 · {kb.visibility === "restricted" ? "指定权限" : "全员可见"}
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>

        {/* 右侧：顶部毫秒级原文速查 + 文档目录 / 命中原文片段 */}
        <div className="flex min-h-0 flex-col">
          <form onSubmit={handleSearch} className="border-b border-border/60 px-6 py-3.5">
            <div className="flex items-center gap-2">
              <div className="relative flex-1">
                <input
                  type="text"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  disabled={kbs.length === 0}
                  placeholder={
                    kbs.length === 0
                      ? "当前暂无可用知识库"
                      : "输入关键词毫秒级速查原文片段（不消耗模型额度），按回车检索..."
                  }
                  className="w-full rounded-lg border border-border bg-background py-2 pr-8 pl-3.5 text-sm outline-none focus:border-primary"
                />
                {searchQuery ? (
                  <button
                    type="button"
                    onClick={clearSearch}
                    className="absolute top-1/2 right-2.5 -translate-y-1/2 text-muted-foreground hover:text-foreground"
                    title="清空搜索"
                  >
                    <X className="size-3.5" />
                  </button>
                ) : null}
              </div>
              <button
                type="submit"
                disabled={searching || kbs.length === 0 || !searchQuery.trim()}
                className="inline-flex items-center gap-1.5 rounded-lg border border-border px-3.5 py-2 text-xs font-medium hover:bg-muted/60 disabled:opacity-50"
              >
                <Search className="size-3.5" />
                {searching ? "检索中..." : "原文速查"}
              </button>
            </div>
          </form>

          <div className="flex-1 overflow-y-auto p-6">
            {hasSearched ? (
              <div className="space-y-3">
                <div className="flex items-center justify-between text-xs text-muted-foreground">
                  <span>原文速查命中 {hits.length} 条</span>
                  <button type="button" onClick={clearSearch} className="text-primary hover:underline">
                    返回文档目录
                  </button>
                </div>
                {graphPaths.length > 0 ? (
                  <div className="rounded-xl border border-violet-500/25 bg-violet-500/5 p-3">
                    <div className="mb-1.5 text-[11px] font-medium text-violet-600 dark:text-violet-300">
                      图谱跨文档关联路径（GraphRAG 自动发现）
                    </div>
                    <div className="flex flex-wrap gap-1.5">
                      {graphPaths.map((p) => (
                        <span
                          key={p}
                          className="rounded-md border border-violet-500/20 bg-background/80 px-2 py-0.5 text-[11px] text-foreground"
                        >
                          {p}
                        </span>
                      ))}
                    </div>
                  </div>
                ) : null}
                {hits.length === 0 ? (
                  <div className="rounded-lg border border-dashed border-border p-8 text-center text-xs text-muted-foreground">
                    未检索到匹配片段，可换个关键词或点击右上角「在主对话中提问」让 AI 深度查找。
                  </div>
                ) : (
                  hits.map((h) => (
                    <div key={h.chunkId} className="rounded-xl border border-border/70 bg-card p-4">
                      <div className="mb-2 flex flex-wrap items-center justify-between gap-2 text-xs">
                        <div className="font-medium text-foreground">
                          [{h.rank}] {h.fileName}
                          {h.pageNumber ? ` · 第 ${h.pageNumber} 页` : ""}
                          {h.sectionTitle ? ` · ${h.sectionTitle}` : ""}
                        </div>
                        {props.onAskInMainChat ? (
                          <button
                            type="button"
                            onClick={() =>
                              triggerMainChat(`基于《${h.fileName}》，请结合文档帮我详细说明「${searchQuery.trim()}」`)
                            }
                            className="inline-flex items-center gap-0.5 text-primary hover:underline"
                          >
                            带此出处去主对话提问
                            <ArrowUpRight className="size-3" />
                          </button>
                        ) : null}
                      </div>
                      {h.chunkType === "qa" && h.question ? (
                        <div className="mb-1 text-xs font-medium text-primary">问：{h.question}</div>
                      ) : null}
                      <div className="whitespace-pre-wrap text-xs leading-relaxed text-muted-foreground">
                        {h.content}
                      </div>
                    </div>
                  ))
                )}
              </div>
            ) : (
              <div className="space-y-2.5">
                <div className="text-xs font-medium text-muted-foreground">
                  已就绪文档目录（{docs.length} 份）
                </div>
                {loadingDocs ? (
                  <div className="py-8 text-center text-xs text-muted-foreground">正在加载文档目录...</div>
                ) : docs.length === 0 ? (
                  <div className="rounded-lg border border-dashed border-border p-8 text-center text-xs text-muted-foreground">
                    当前范围内暂无已就绪文档。
                  </div>
                ) : (
                  docs.map((d) => (
                    <div
                      key={d.id}
                      className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border/70 bg-card px-4 py-3"
                    >
                      <div className="flex min-w-0 items-center gap-2.5">
                        <span className="inline-flex shrink-0 items-center justify-center rounded-md bg-primary/10 px-2 py-0.5 text-[10px] font-semibold uppercase text-primary">
                          {d.fileExt || "DOC"}
                        </span>
                        <div className="min-w-0">
                          <div className="flex items-center gap-1.5 truncate text-xs font-medium text-foreground">
                            <FileText className="size-3.5 shrink-0 text-muted-foreground" />
                            <span className="truncate">{d.fileName}</span>
                          </div>
                          <div className="mt-0.5 text-[11px] text-muted-foreground">
                            {d.docNo} · {d.chunkCount} 个分块
                            {d.fileSize ? ` · ${formatBytes(d.fileSize)}` : ""}
                            {d.createTime ? ` · ${d.createTime.replace("T", " ").slice(0, 16)}` : ""}
                          </div>
                        </div>
                      </div>
                      {props.onAskInMainChat ? (
                        <button
                          type="button"
                          onClick={() => triggerMainChat(`请结合《${d.fileName}》帮我解答：`)}
                          className="inline-flex shrink-0 items-center gap-0.5 text-xs text-primary hover:underline"
                        >
                          去主对话提问
                          <ArrowUpRight className="size-3.5" />
                        </button>
                      ) : null}
                    </div>
                  ))
                )}
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
