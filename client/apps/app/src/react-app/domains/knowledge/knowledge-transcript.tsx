/** @jsxImportSource react */
import { useLayoutEffect, useMemo, useRef, useState } from "react";
import { ArrowUpRight, BookMarked, Check, CheckCheck, Copy, FileText, ListChecks, LoaderCircle, PanelsTopLeft } from "lucide-react";
import { turnPath, useKnowledgeRoom, type Turn } from "./knowledge-room";
import type { UsedResource } from "@openwork/types/den/managed-resources";
import type { Answer, Citation } from "./knowledge-stream";
import { SourcePanel, useKnowledgeRead } from "./knowledge-base-view";
import { citationPage, verifiedHighlight } from "./knowledge-source";

const status = {
  queued: "正在排队", accepted: "已受理", retrieving: "正在检索资料", generating: "正在生成回答", checking: "正在核对引文",
  cancelled: "本轮已停止", completed: "已完成", unknown: "结果待核实，请核对原消息状态，避免重复计费。",
  revoked: "已无权查看本轮内容", source_changed: "原文已更新，请重新选择资料。", expired: "本轮内容已过期",
  failed: "本轮未完成，请稍后重试。",
};
const failures: Record<string, string> = {
  "401": "登录已失效，请重新登录。", "403": status.revoked, "409": status.source_changed,
  "426": "请联系管理员升级企业服务或客户端。", "429": "请求受限，请稍后再试或联系管理员核对额度。",
  invalid_template: "请重新选择模板并检查日期、必填项和选项。",
  invalid_skill: "技能不可用，请重新选择。",
  invalid_scope: "资料范围已变化，请重新选择。",
  quota_exceeded: "企业额度或调用频率受限，请稍后再试或联系管理员申请提额。",
  source_changed: status.source_changed, access_revoked: status.revoked,
  busy: "会话正忙，请稍后再试。", timeout: "本轮超时，请核对使用记录。",
  offline: "未能核验权限，请联网后重试。", save_failed: "结果未保存，请凭运行号联系管理员核对。",
};
const usage = { recorded: "用量已记录", pending: "用量待核实", not_called: "未调用模型" };
const badge = "inline-flex h-5 min-w-5 shrink-0 items-center justify-center rounded bg-blue-50 px-1 text-xs font-medium text-blue-700 dark:bg-blue-950 dark:text-blue-200";

/** 使用本轮服务端核验的实际版本，不能用当前清单覆盖历史版本。 */
function versionText(resource: UsedResource) {
  return `${resource.name} · v${resource.version}（修订 ${resource.revision}）`;
}

/** 只允许主动复制运行号，不复制正文、模型请求或引文。 */
function Usage({ turn }: { turn: Turn }) {
  const [copy, setCopy] = useState<"idle" | "ok" | "failed">("idle");
  const { result, turnId } = turn;
  const applied = result?.applied;
  if (!turnId) return null;
  async function copyId() {
    try { await navigator.clipboard.writeText(turnId!); setCopy("ok"); }
    catch { setCopy("failed"); }
  }
  return <details className="mt-4 text-xs text-muted-foreground">
    <summary className="inline-flex cursor-pointer items-center gap-1 hover:text-foreground"><ListChecks className="size-4" />使用记录</summary>
    <dl className="mt-2 grid grid-cols-[auto_minmax(0,1fr)] items-baseline gap-x-4 gap-y-2 border-l-2 border-border pl-3 leading-5">
      <dt>运行编号</dt><dd className="flex flex-wrap items-center gap-2"><code className="select-text">{turnId}</code>
        <button type="button" aria-label="复制运行号" title="复制运行号" className="text-blue-600" onClick={copyId}>
          {copy === "ok" ? <Check className="size-4" /> : <Copy className="size-4" />}
        </button><span role="status">{copy === "ok" ? "已复制" : copy === "failed" ? "请手动复制运行号" : ""}</span></dd>
      <dt>处理状态</dt><dd>{status[turn.phase]}{applied && ` · ${usage[applied.usageState]}`}</dd>
      {applied?.model && <><dt>实际模型</dt><dd>{applied.model}</dd></>}
      {applied?.template && <><dt>企业模板</dt><dd>{versionText(applied.template)}</dd></>}
      {applied?.skill && <><dt>企业技能</dt><dd>{versionText(applied.skill)}</dd></>}
      {!!applied?.instructions.length && <><dt>企业指令</dt><dd>{applied.instructions.map(versionText).join("，")}</dd></>}
      {!!applied?.knowledgeSources.length && <><dt>知识库版本</dt><dd>{applied.knowledgeSources.map(k => `${k.id} · v${k.revision}`).join("，")}</dd></>}
      {!!result?.citations.length && <><dt>企业文件</dt><dd>{Array.from(new Set(result.citations.map(h => `${h.fileName} · ${h.sourceVersion}`))).join("，")}</dd></>}
    </dl>
  </details>;
}

/** 切换引用会销毁上一条请求和原文，不以题名猜测版本。 */
function CitationBody({ hit, turnId }: { hit: Citation; turnId: string }) {
  const { room } = useKnowledgeRoom();
  const key = room ? turnPath(room.identity, `/${turnId}/citations/${hit.citationId}`) : "";
  const { data, loading, error, retry, status: code } = useKnowledgeRead(key, citationPage);
  useLayoutEffect(() => {
    if (code && [401, 403, 404, 409, 410].includes(code)) room?.invalidate();
  }, [room, code]);
  const range = data && verifiedHighlight(data, hit);
  const mark = useRef<HTMLElement>(null);
  useLayoutEffect(() => {
    if (range) mark.current?.scrollIntoView({ block: "center", behavior: "instant" });
  }, [range]);
  if (loading) return <p className="p-4 text-sm" role="status">正在核对原文…</p>;
  if (!data || !range) return <p role="alert" className="p-4 text-sm">
    {error ?? "原文已变更，请重新选择"} <button type="button" className="text-blue-600 hover:underline" onClick={retry}>重试</button>
  </p>;
  return <div className="flex min-h-0 flex-1 flex-col bg-muted/30 p-4 text-sm [overflow-wrap:anywhere]">
    <div className="mb-4 flex items-center gap-3">
      <FileText className="size-5 shrink-0 text-blue-600" />
      <div className="min-w-0"><h3 className="line-clamp-3 font-medium" title={hit.fileName}>{hit.fileName}</h3>
        <p className="text-xs text-muted-foreground">{hit.sourceVersion} · 已发布</p></div>
    </div>
    <article className="min-h-0 flex-1 overflow-y-auto overscroll-contain rounded-md border border-border bg-background p-4">
      {data.paragraphs.map((p, i) => <section key={i} className="mb-4">
        <h4 className="mb-3 border-b border-border pb-3 text-xs text-muted-foreground">{p.locator}</h4>
        <p className="whitespace-pre-wrap leading-7">{i !== range.paragraph ? p.text : <>
          {p.text.slice(0, range.start)}<mark ref={mark} className="rounded-sm bg-amber-100 px-0.5 py-1 text-amber-950">{p.text.slice(range.start, range.end)}</mark>{p.text.slice(range.end)}
        </>}</p>
      </section>)}
    </article>
  </div>;
}

/** 核对结论仅使用服务端给出的编号关联原句，企业纯文本回答明确区分资料来源。 */
function Evidence({ result }: { result: Answer }) {
  const [active, setActive] = useState<number>();
  const [opened, open] = useState<Citation>();
  const hits = result.citations;
  function show(hit: Citation) {
    setActive(hit.number);
    open(hit);
  }
  if (result.retrievalMode === "none") return <>
    <p className="mb-2 text-xs text-muted-foreground">未引用企业资料</p>
    <p className="whitespace-pre-wrap leading-7">{result.answer}</p>
  </>;
  if (result.outcome === "no_evidence") return <p>未找到可靠依据。请核对资料范围或向制度负责人确认。</p>;
  if (result.outcome === "retrieval_only") return <>
    <p className="font-medium">仅检索结果，模型暂不可用</p>
    {result.clues?.map((clue, i) => <blockquote key={i} className="my-2 border-l-2 border-border pl-3">
      {clue.text}<footer className="text-xs text-muted-foreground">{clue.fileName} · {clue.sourceVersion} · {clue.locator}</footer>
    </blockquote>)}
  </>;
  return <>
    {result.outcome === "conflict" && <p className="font-medium text-amber-700 dark:text-amber-300">资料存在冲突，请向制度负责人核实。</p>}
    {!!result.checks?.length && <section className="mb-4 grid gap-2" aria-label="核对结果">
      <h4 className="font-medium">核对结果</h4>
      {result.checks.map((check, index) => <p className="whitespace-pre-wrap leading-6" key={index}>
        {check.text}
        {check.citationNumbers.map(n => <button type="button" key={n} aria-label={`核对依据 ${n}`}
          className={`${badge} ml-1 align-middle hover:underline`} onClick={() => show(hits[n - 1])}>{n}</button>)}
      </p>)}
    </section>}
    {hits.map(h => <p key={h.citationId} className="whitespace-pre-wrap leading-7">{h.quote}
      <button type="button" aria-label={`引用 ${h.number}`} className={`${badge} ml-1 align-middle hover:underline`}
        onFocus={() => setActive(h.number)} onClick={() => show(h)}>{h.number}</button>
    </p>)}
    <h4 className="mb-1 mt-5 flex items-center gap-1 text-xs text-muted-foreground"><BookMarked className="size-3.5" />引用依据 · {hits.length}</h4>
    {hits.map(h => <button key={h.citationId} type="button" aria-label={`来源 ${h.number} ${h.fileName}`}
      className={`flex w-full items-start gap-2 rounded-md px-2 py-2 text-left text-xs leading-5 hover:bg-muted ${active === h.number ? "bg-muted" : ""}`}
      onFocus={() => setActive(h.number)} onClick={() => show(h)}>
      <span className={badge}>{h.number}</span><span className="min-w-0">{h.fileName}
        <span className="ml-2 text-muted-foreground">{h.sourceVersion} · {h.locator}</span>
      </span><ArrowUpRight className="ml-auto size-4 shrink-0 text-muted-foreground" />
    </button>)}
    {opened && <SourcePanel close={() => open(undefined)}>
      <CitationBody key={opened.citationId} turnId={result.turnId} hit={opened} />
      {hits.length > 1 && <nav aria-label="切换依据" className="mt-auto flex flex-wrap items-center gap-2 border-t border-border p-4">
        {hits.map(h => <button key={h.citationId} type="button" aria-pressed={opened === h}
          onClick={() => show(h)} className="rounded-md px-2 py-1 text-sm hover:bg-muted aria-pressed:bg-blue-100 aria-pressed:text-blue-800">依据 {h.number}</button>)}
      </nav>}
    </SourcePanel>}
  </>;
}

/** 状态和错误文案来自本地白名单，不渲染上游异常或 HTML。 */
function KnowledgeTurn({ turn }: { turn: Turn }) {
  const { room, busy } = useKnowledgeRoom();
  const running = ["queued", "accepted", "retrieving", "generating", "checking"].includes(turn.phase);
  const retry = ["failed", "revoked", "expired", "source_changed"].includes(turn.phase) || turn.result?.outcome === "no_evidence";
  return <article data-knowledge-turn className="mx-auto w-full max-w-3xl px-2 py-4 text-sm [overflow-wrap:anywhere] md:px-10">
    {(turn.question || turn.pick?.template) && <div className="mb-4 ml-auto w-fit max-w-[90%] whitespace-pre-wrap rounded-2xl bg-muted px-4 py-2.5">
      {turn.pick?.template && <p>{turn.pick.template.preview}</p>}
      {turn.question && <p>{turn.question}</p>}
    </div>}
    <div className="mb-2 flex flex-wrap items-center gap-2">
      <span className="inline-flex items-center gap-1.5 font-semibold"><PanelsTopLeft className="size-5" />Haoz Work</span>
      {turn.pick && <span className="inline-flex min-w-0 items-center gap-1 text-xs text-muted-foreground">
        {turn.result && <CheckCheck className="size-4 shrink-0 text-emerald-600" />}{turn.pick.label}
      </span>}
    </div>
    {turn.result ? <Evidence result={turn.result} /> : <p role="status" className="flex items-center gap-2 leading-6">
      {running && <LoaderCircle className="size-4 animate-spin" />}
      {turn.phase === "failed" && turn.reason && Object.hasOwn(failures, turn.reason) ? failures[turn.reason] : status[turn.phase]}
    </p>}
    {retry && <button type="button" className="mt-2 text-sm text-blue-600 hover:underline disabled:opacity-50" disabled={!!busy}
      onClick={() => room?.state.setState({ picking: true })}>重新选择资料</button>}
    <Usage turn={turn} />
  </article>;
}

/** 仅供当前工作区主消息列表渲染，不参加个人历史索引、记忆和标题生成。 */
export function useKnowledgeTimeline(workspace: string, session?: string | null) {
  const { room, turns } = useKnowledgeRoom();
  return useMemo(() => room?.identity.workspace === workspace && room.identity.session === session
    ? turns.map(turn => ({ key: `knowledge:${turn.clientMessageId}`, createdAt: Date.parse(turn.createdAt),
        content: <KnowledgeTurn key={turn.clientMessageId} turn={turn} /> }))
    : [], [room, turns, workspace, session]);
}
