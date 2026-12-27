import { createParser } from "eventsource-parser";
import { z } from "zod";
import { usedResource } from "@openwork/types/den/managed-resources";
import { knowledgeId, type KnowledgePick } from "./knowledge-selection";

const id = z.string().regex(/^[\w:-]{1,128}$/);
const receipt = z.object({ turnId: id, requestId: id });
const applied = z.object({
  requestId: id, attemptId: id.optional(), model: z.string().optional(), modelAlias: z.string().optional(),
  usageState: z.enum(["recorded", "not_called", "pending"]),
  template: usedResource.optional(), skill: usedResource.optional(),
  instructions: z.array(usedResource).refine(items => new Set(items.map(i => i.id)).size === items.length).default([]),
  knowledgeSources: z.array(z.object({ id: knowledgeId, revision: z.string() })),
});
const source = z.object({ fileName: z.string(), sourceVersion: z.string(), locator: z.string() });
const citations = z.array(source.extend({ citationId: id, number: z.number().int(), quote: z.string().min(1) }));
const clues = z.array(source.extend({ text: z.string() })).optional();
const checks = z.array(z.object({
  text: z.string().trim().min(1).max(2000),
  citationNumbers: z.array(z.number().int().positive()).refine(numbers => new Set(numbers).size === numbers.length),
})).max(50).optional();
const evidence = z.object({ hits: citations, clues, checks, retrievalMode: z.string() });
const outcome = z.enum(["answered", "conflict", "retrieval_only", "no_evidence"]);
const terminal = z.object({ ok: z.literal(true), outcome, applied, turnId: id });
const phases = ["retrieving", "generating", "checking"] as const;
export type Progress = { phase: "accepted" | typeof phases[number]; turnId: string };

/** 资料问答严格匹配引用原句，差旅判定独立校验编号。未选库时的纯文本不能作为制度依据。 */
export const answerSchema = z.object({
  turnId: id, outcome, applied, answer: z.string(), citations, clues, checks, retrievalMode: z.string(),
}).refine(data => {
  const cited = data.outcome === "answered" || data.outcome === "conflict";
  const hits = data.citations;
  if (data.retrievalMode === "none") {
    return data.outcome === "answered" && !hits.length && !data.applied.knowledgeSources.length && !data.checks?.length
      && !data.clues?.length && !!data.answer.trim() && !!(data.applied.template || data.applied.skill || data.applied.instructions.length);
  }
  if (data.checks?.length && (!data.applied.skill ||
    data.checks.some(check => check.citationNumbers.some(n => n > hits.length)))) return false;
  return cited === (hits.length > 0) && (data.outcome !== "conflict" || hits.length > 1)
    && (data.outcome === "retrieval_only") === !!data.clues?.length
    && new Set(hits.map(h => h.citationId)).size === hits.length
    && hits.every((h, i) => h.number === i + 1)
    && data.answer === hits.map(h => `${h.quote} [${h.number}]`).join("\n");
});
export type Answer = z.infer<typeof answerSchema>;
export type Citation = Answer["citations"][number];
export const turnSummary = z.object({ turnId: id, clientMessageId: id, createdAt: z.string(),
  state: z.enum(["accepted", "running", "completed", "failed", "cancelled", "unknown", "expired", "source_changed", "revoked"]) });
export const turnList = z.object({ items: z.array(turnSummary), nextCursor: id.optional() });
export const turnDetail = turnSummary.extend({
  question: z.string(), inventoryRevision: z.string(), reasonCode: z.string().optional(),
  scope: z.discriminatedUnion("mode", [
    z.object({ mode: z.literal("none") }),
    z.object({ mode: z.literal("allAuthorized") }),
    z.object({ mode: z.literal("kbs"), kbIds: z.array(knowledgeId).min(1) }),
    z.object({ mode: z.literal("documents"), kbIds: z.array(knowledgeId).min(1), documentIds: z.array(knowledgeId).min(1) }),
  ]),
});

/** 移除或更换选择后即使选回原库，也不应自动拼接旧上下文。 */
export function followUp(previous: { pick?: KnowledgePick; turnId?: string; outcome?: string } | undefined, pick: KnowledgePick) {
  if (pick.template || previous?.pick?.template || previous?.pick?.skill?.id !== pick.skill?.id
    || previous?.pick?.skill?.revision !== pick.skill?.revision) return undefined;
  return previous?.outcome === "answered" && previous.pick?.revision === pick.revision
    && previous.pick.context === pick.context && JSON.stringify(previous.pick.scope) === JSON.stringify(pick.scope)
    ? previous.turnId : undefined;
}

export class KnowledgeFailure extends Error {}

/** 允许任意网络分包和心跳；最终结果等待 EOF，拒绝第二个终态。 */
export async function readAnswer(body: ReadableStream<Uint8Array>, report: (progress: Progress) => void): Promise<Answer> {
  let accepted: z.infer<typeof receipt> | undefined;
  let sources: z.infer<typeof evidence> | undefined;
  let answer = "";
  let seq = 0;
  let phase = -1;
  let result: Answer | undefined;
  const invalid = () => { throw new Error("问答结果待核实"); };
  const parser = createParser({
    onError: invalid,
    onEvent({ event, data }) {
      const value = JSON.parse(data);
      if (value.seq !== ++seq || result) return invalid();
      if (event === "error") {
        const error = z.object({ requestId: id, code: id }).parse(value);
        if (accepted && accepted.requestId !== error.requestId) return invalid();
        throw new KnowledgeFailure(error.code);
      }
      if (event === "accepted" && seq === 1) {
        accepted = receipt.parse(value);
        return report({ phase: "accepted", turnId: accepted.turnId });
      }
      if (!accepted) return invalid();
      if (event === "status" && !sources) {
        const next = z.enum(phases).parse(value.phase);
        if (phases.indexOf(next) <= phase) return invalid();
        phase = phases.indexOf(next);
        return report({ phase: next, turnId: accepted.turnId });
      }
      if (event === "citations" && !sources) {
        sources = evidence.parse(value);
        return;
      }
      if (!sources) return invalid();
      if (event === "delta") {
        answer += z.string().min(1).parse(value.content);
        return;
      }
      if (event !== "done") return invalid();
      const end = terminal.parse(value);
      if (end.turnId !== accepted.turnId || end.applied.requestId !== accepted.requestId) return invalid();
      result = answerSchema.parse({ ...end, citations: sources.hits, clues: sources.clues, checks: sources.checks, retrievalMode: sources.retrievalMode, answer });
    },
  });
  const reader = body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  try {
    let size = 0;
    for (;;) {
      const chunk = await reader.read();
      if (chunk.done) break;
      if ((size += chunk.value.length) > 2_000_000) return invalid();
      parser.feed(decoder.decode(chunk.value, { stream: true }));
    }
    parser.feed(decoder.decode());
    return result ?? invalid();
  } finally {
    void reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}
