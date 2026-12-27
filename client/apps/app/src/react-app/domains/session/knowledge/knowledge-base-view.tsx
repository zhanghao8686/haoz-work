/** @jsxImportSource react */
import * as React from "react";
import { ArrowUpRight, BookOpen, ChevronLeft, ChevronRight, FileText, Plus, RefreshCw, Search, WifiOff, X } from "lucide-react";
import { z } from "zod";
import { createDenClient, DenApiError, isDenSessionSnapshotCurrent, readDenSettings } from "@/app/lib/den";
import { readManagedInventory } from "@/app/cloud/desktop-cloud-sync";
import type { InventoryAccess } from "./knowledge-selection";
import { knowledgeId, knowledgeSelection, type KnowledgeSelection } from "./knowledge-selection";

type KnowledgeViewProps = InventoryAccess & {
  onAskInMainChat?: (selection: KnowledgeSelection, label: string) => void;
};
const docsSchema = z.object({ items: z.array(z.object({
  id: knowledgeId, kbId: knowledgeId, fileName: z.string(), sourceVersion: z.string().min(1), chunkCount: z.number().int(),
})) });
const hitsSchema = z.object({ hits: z.array(z.object({
  kbId: knowledgeId, documentId: knowledgeId, chunkId: knowledgeId, sourceVersion: z.string(),
  locator: z.string().nullish(), content: z.string(),
})) });
const pageSchema = z.object({
  documentId: knowledgeId, fileName: z.string(), sourceVersion: z.string(), nextCursor: z.string().regex(/^\d+$/).optional(),
  paragraphs: z.array(z.object({ chunkId: knowledgeId, locator: z.string(), text: z.string() })).min(1).max(3),
});
type DocumentItem = z.infer<typeof docsSchema>["items"][number];
type Target = { doc: DocumentItem; locator?: string };
const action = "inline-flex shrink-0 items-center justify-center gap-1.5 rounded-md border border-border px-3 py-2 text-sm hover:bg-muted disabled:opacity-50";
const blue = "inline-flex shrink-0 items-center gap-1 text-sm font-medium text-blue-600 hover:underline disabled:opacity-50 dark:text-blue-400";

/** 旧查询完成时，本次选择、登录及清单必须仍与发起请求时相同。 */
export function useKnowledgeRead<T>(key: string, schema: z.ZodType<T>, body?: Record<string, unknown>, invalidate?: () => void) {
  const [retry, setRetry] = React.useState(0);
  const payload = body && JSON.stringify(body);
  const snapshot = readManagedInventory().snapshot;
  const query = React.useMemo(() => {
    let value: { data?: T; error?: string; status?: number } | undefined;
    /** 为当前组件单独保存原件，退出后不在全局查询缓存保留正文。 */
    function subscribe(notify: () => void) {
      if (!key || !snapshot) return () => {};
      const settings = readDenSettings();
      const request = new AbortController();
      const current = () => !request.signal.aborted && isDenSessionSnapshotCurrent(settings)
        && readManagedInventory().snapshot === snapshot;
      const client = createDenClient({ ...settings, token: settings.authToken });
      void client.knowledge(snapshot.organizationId, payload ? "search" : key, request.signal, payload && JSON.parse(payload))
        .then(data => schema.parse(data))
        .then(data => {
          if (!current()) return;
          value = { data };
          notify();
        }).catch(error => {
          if (!current()) return;
          const status = error instanceof DenApiError ? error.status : undefined;
          const message = status && [401, 403, 404].includes(status)
            ? "资料不可用，请重新核验权限" : status === 409 ? "原文已变更，请重新选择" : "资料加载失败，请重试";
          value = { error: message, status };
          if (status && [401, 403, 404, 409, 410].includes(status)) invalidate?.();
          notify();
        });
      return () => request.abort();
    }
    return { subscribe, read: () => value };
  }, [key, schema, payload, retry, snapshot, invalidate]);
  const value = React.useSyncExternalStore(query.subscribe, query.read);
  return { ...value, loading: !!key && !value, retry: () => setRetry(n => n + 1) };
}

/** 清单失效时卸载目录、预览及所有旧查询，恢复后按新修订重新取数。 */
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

/** 使用已同步的清单，不按名称匹配，也不自动查询所有库。 */
function AuthorizedKnowledgeView(props: KnowledgeViewProps) {
  const libraries = props.inventory.snapshot!.resources.knowledgeBases;
  const [kb, setKb] = React.useState(libraries[0]?.id ?? "");
  const [generation, setGeneration] = React.useState(0);
  return (
    <section aria-label="企业知识" className="h-full min-w-0 flex-1 overflow-y-auto bg-background text-foreground">
      <div className="mx-auto max-w-3xl p-4 sm:p-6">
        <header className="mb-4 flex items-center justify-between gap-2">
          <h1 className="text-base font-semibold">企业知识</h1>
          <button type="button" className={action} onClick={async () => { await props.refresh(); setGeneration(n => n + 1); }}>
            <RefreshCw className="size-4" />刷新
          </button>
        </header>
        {props.inventory.status === "unconfirmed" && <p role="status" className="mb-2 text-xs text-muted-foreground">已应用，等待服务端确认</p>}
        {kb ? <Library key={`${kb}:${generation}`} libraries={libraries} kb={kb} change={setKb} select={props.onAskInMainChat} />
          : <p role="status" className="text-sm text-muted-foreground">当前没有可查看的知识库</p>}
      </div>
    </section>
  );
}

/** 文件名本地过滤，提交检索词才发送检索请求；每个命中仍须对应当前列表中的同版文件。 */
function Library({ libraries, kb, change, select }: {
  libraries: { id: string; name: string }[]; kb: string; change: (id: string) => void; select?: KnowledgeViewProps["onAskInMainChat"];
}) {
  const docs = useKnowledgeRead(`${kb}/documents`, docsSchema);
  const [input, setInput] = React.useState("");
  const [query, setQuery] = React.useState("");
  const [target, setTarget] = React.useState<Target | null>(null);
  const hits = useKnowledgeRead(query, hitsSchema, query ? { query, scope: { mode: "kbs", kbIds: [kb] }, topK: 20 } : undefined);
  const files = docs.data?.items.filter(doc => doc.kbId === kb) ?? [];
  const matches = files.filter(doc => doc.fileName.toLowerCase().includes(input.trim().toLowerCase()));
  const rows = (hits.data?.hits ?? []).flatMap(hit => {
    const doc = files.find(d => d.id === hit.documentId && d.sourceVersion === hit.sourceVersion);
    return hit.kbId === kb && doc && hit.locator ? [{ doc, hit, locator: hit.locator }] : [];
  });
  const problem = docs.error ? docs : hits.error ? hits : null;
  const loading = docs.loading || hits.loading;
  const choose = select ? (doc?: DocumentItem) => select(knowledgeSelection(kb, doc),
    doc ? `${doc.fileName} · ${doc.sourceVersion}` : libraries.find(item => item.id === kb)!.name) : undefined;
  return <>
    <form className="flex items-center gap-2 rounded-lg border border-border px-3 py-2 focus-within:border-blue-500"
      onSubmit={event => { event.preventDefault(); if (input.trim() === query) hits.retry(); else setQuery(input.trim()); }}>
      <input aria-label="查找资料" className="min-w-0 flex-1 bg-transparent text-sm outline-none" placeholder="搜索文件名、条款或正文"
        value={input} maxLength={6000} onChange={event => { setInput(event.target.value); setQuery(""); }} />
      {input && <button type="button" title="清空" aria-label="清空" onClick={() => { setInput(""); setQuery(""); }}><X className="size-4" /></button>}
      <button type="submit" className={blue} title="检索段落" aria-label="检索段落" disabled={!input.trim() || loading}>
        <Search className="size-4" />
      </button>
    </form>
    <div className="my-4 flex flex-wrap gap-2">
      {libraries.map(item => <button type="button" key={item.id} aria-pressed={kb === item.id}
        className={`${action} max-w-full text-left aria-pressed:border-blue-500 aria-pressed:bg-blue-50 aria-pressed:text-blue-700 dark:aria-pressed:bg-blue-950 dark:aria-pressed:text-blue-300`}
        onClick={() => change(item.id)}>
        <BookOpen className="size-4 shrink-0" /><span className="min-w-0 [overflow-wrap:anywhere]">{item.name}</span>
      </button>)}
    </div>
    <div className="flex flex-wrap items-center justify-between gap-2 text-sm text-muted-foreground">
      <span>{docs.loading ? "正在加载文档…" : `${files.length} 份文档`}</span>
      {choose && <button type="button" className={blue} disabled={!files.length || !!problem} onClick={() => choose()}>
        使用整个库<ArrowUpRight className="size-4" />
      </button>}
    </div>
    {problem ? <p role="alert" className="my-4 text-sm">{problem.error} <button className={blue} onClick={problem.retry}>重试</button></p>
      : loading ? <p role="status" className="my-4 text-sm text-muted-foreground">正在核对资料…</p>
        : !matches.length && !rows.length && <p role="status" className="my-6 text-sm text-muted-foreground">
          {!files.length ? "当前范围没有可用文件" : query ? "未找到匹配资料" : "没有同名文件"}
        </p>}
    {!problem && !loading && <>
      {matches.map(doc => <div key={doc.id} className="flex flex-wrap items-center gap-3 border-b border-border py-4">
        <button type="button" className="flex min-w-0 flex-[1_1_15rem] items-center gap-3 text-left" onClick={() => setTarget({ doc })}>
          <FileText className="size-5 shrink-0 text-blue-600" />
          <span className="min-w-0 text-sm [overflow-wrap:anywhere]"><b>{doc.fileName}</b>
            <span className="mt-1 block text-xs text-muted-foreground">{doc.sourceVersion} · {doc.chunkCount} 段 · 预览原文</span>
          </span>
        </button>
        {choose && <button type="button" className={action} onClick={() => choose(doc)}><Plus className="size-4" />带入对话</button>}
      </div>)}
      {rows.length > 0 && <h2 className="mt-6 text-sm font-medium">命中段落</h2>}
      {rows.map(({ doc, hit, locator }) => <button type="button" key={hit.chunkId} className="block w-full border-b border-border py-4 text-left text-sm [overflow-wrap:anywhere] hover:text-blue-600"
        onClick={() => setTarget({ doc, locator })}>
        <b>{doc.fileName} · {doc.sourceVersion} · {locator}</b>
        <span className="mt-1 line-clamp-3 whitespace-pre-wrap">{hit.content}</span>
      </button>)}
    </>}
    {target && <Preview target={target} close={() => setTarget(null)} choose={choose} />}
  </>;
}

/** 目录和消息共用原文侧栏；切换内容不重挂对话框，关闭回到初始触发器。 */
export function SourcePanel({ close, children }: { close: () => void; children: React.ReactNode }) {
  const dialog = React.useCallback((el: HTMLDialogElement | null) => {
    if (!el) return;
    const trigger = document.activeElement;
    el.showModal();
    return () => {
      el.close();
      if (trigger instanceof HTMLElement && trigger.isConnected) trigger.focus({ preventScroll: true });
    };
  }, []);
  return (
    <dialog ref={dialog} aria-label="原文依据" onCancel={event => { event.preventDefault(); close(); }}
      className="fixed inset-y-0 right-0 m-0 ml-auto h-dvh max-h-none w-full max-w-none bg-background p-0 text-foreground shadow-lg backdrop:bg-black/20 sm:max-w-[440px]">
      <div className="flex h-full flex-col">
        <header className="flex items-center justify-between border-b border-border p-4">
          <b>原文依据</b><button type="button" title="关闭" aria-label="关闭原文" onClick={close}><X className="size-5" /></button>
        </header>
        {children}
      </div>
    </dialog>
  );
}

/** 目录预览按服务端游标翻页。 */
function Preview({ target, close, choose }: { target: Target; close: () => void; choose?: (doc: DocumentItem) => void }) {
  const [cursors, setCursors] = React.useState<string[]>([]);
  const { doc, locator } = target;
  const params = new URLSearchParams({ sourceVersion: doc.sourceVersion });
  if (cursors.length) params.set("cursor", cursors[cursors.length - 1]);
  else if (locator) params.set("locator", locator);
  const result = useKnowledgeRead(`${doc.kbId}/documents/${doc.id}/preview?${params}`, pageSchema);
  const page = result.data?.documentId === doc.id && result.data.sourceVersion === doc.sourceVersion ? result.data : null;
  return (
    <SourcePanel close={close}>
        <article key={params.toString()} className="min-h-0 flex-1 overflow-y-auto p-5 text-sm [overflow-wrap:anywhere]">
          {result.loading ? <p role="status">正在核对原文…</p> : !page ? <p role="alert">
            {result.error ?? "原文已变更，请重新选择"} <button className={blue} onClick={result.retry}>重试</button></p> : <>
            <h2 className="text-base font-semibold">{page.fileName}</h2>
            <p className="mb-5 text-muted-foreground">{page.sourceVersion} · 已发布</p>
            {page.paragraphs.map(p => <section key={p.chunkId} className="mb-6">
              <h3 className="mb-2 font-medium text-muted-foreground">{p.locator}</h3>
              <p className="whitespace-pre-wrap leading-7">{p.text}</p>
            </section>)}
          </>}
        </article>
        <footer className="flex flex-wrap items-center gap-3 border-t border-border p-4">
          <button type="button" title="上一页" aria-label="上一页" className={action} disabled={!cursors.length || result.loading}
            onClick={() => setCursors(cursors.slice(0, -1))}><ChevronLeft className="size-4" /></button>
          <button type="button" title="下一页" aria-label="下一页" className={action} disabled={!page?.nextCursor}
            onClick={() => page?.nextCursor && setCursors([...cursors, page.nextCursor])}><ChevronRight className="size-4" /></button>
          {choose && page && <button type="button" className={`${blue} ml-auto`} onClick={() => { close(); choose(doc); }}>
            <Plus className="size-4" />带入对话
          </button>}
        </footer>
    </SourcePanel>
  );
}
