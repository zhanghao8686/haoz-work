import { expect, test } from "bun:test";
import { followUp, readAnswer } from "../src/react-app/domains/session/knowledge/knowledge-stream";

const pick = { revision: "v1", scope: { mode: "kbs" as const, kbIds: ["1"] }, label: "测试", draftText: "" };
const turnId = "trn_first";
const requestId = "req_first";
const applied = { requestId, usageState: "recorded", knowledgeSources: [{ id: "1", revision: "1" }], model: "test" };
const hit = { citationId: "cite_first", number: 1, quote: "限额 400 元。", sourceVersion: "doc", locator: "第 4 条", fileName: "制度" };
const events = [
  ["accepted", { turnId, requestId }],
  ["status", { phase: "retrieving" }],
  ["status", { phase: "checking" }],
  ["citations", { hits: [hit], retrievalMode: "keyword" }],
  ["delta", { content: `${hit.quote} [1]` }],
  ["done", { ok: true, outcome: "answered", applied, turnId }],
] as const;

/** 故意逐字节分割中文、换行和心跳。 */
function stream(order: number[], text?: string) {
  const raw = order.map(i => `: keep-alive\r\nevent:${events[i][0]}\r\ndata:${JSON.stringify({
    ...events[i][1], seq: i + 1, ...(i === 4 && text ? { content: text } : {}),
  })}\r\n\r\n`).join("");
  return new ReadableStream<Uint8Array>({ start(c) {
    for (const byte of new TextEncoder().encode(raw)) c.enqueue(Uint8Array.of(byte));
    c.close();
  } });
}

test("完整核验后才发布答案，相同版本相同范围才追问", async () => {
  const result = await readAnswer(stream([0, 1, 2, 3, 4, 5]), () => {});
  expect(result.answer).toBe(`${hit.quote} [1]`);
  expect(followUp({ ...result, pick }, pick)).toBe(turnId);
  expect(followUp({ ...result, pick }, { ...pick, revision: "v2" })).toBeUndefined();
  expect(followUp({ ...result, pick }, { ...pick, scope: { mode: "documents", kbIds: ["1"], documentIds: ["9"] } })).toBeUndefined();
  expect(followUp({ ...result, pick, outcome: "conflict" }, pick)).toBeUndefined();
});

test("断流、乱序、重复终态、无依据正文都不能伪装成功", async () => {
  for (const order of [[0, 1, 2, 3, 4], [0, 2, 1], [0, 1, 2, 3, 4, 5, 5]]) {
    await expect(readAnswer(stream(order), () => {})).rejects.toThrow();
  }
  await expect(readAnswer(stream([0, 1, 2, 3, 4, 5], "另一个数值 [1]"), () => {})).rejects.toThrow();
});

test("受管未选库回答与核对结果的证据契约分开校验", async () => {
  const receipt = { id: "res_1", revision: "4", version: "1.2", name: "差旅核对" };
  const usage = { ...applied, skill: receipt, instructions: [{ ...receipt, id: "res_2" }] };
  const checks = [{ text: "超出 60 元", citationNumbers: [1] }];
  const streamOf = (hits: object[], retrievalMode: string, content: string, review?: typeof checks) => {
    const raw = [
      ["accepted", { turnId, requestId }],
      ["citations", { hits, retrievalMode, checks: review }],
      ["delta", { content }],
      ["done", { ok: true, outcome: "answered", turnId, applied: { ...usage, knowledgeSources: hits.length ? applied.knowledgeSources : [] } }],
    ].map(([event, data], i) => `event:${event}\ndata:${JSON.stringify({ ...Object(data), seq: i + 1 })}\n\n`).join("");
    return new Response(raw).body!;
  };
  const read = (checks: Array<{ text: string; citationNumbers: number[] }>) =>
    readAnswer(streamOf([hit], "keyword", hit.quote + " [1]", checks), () => {});
  expect(await read(checks)).toMatchObject({ checks, applied: { skill: receipt } });
  await expect(read([{ text: "错误引用", citationNumbers: [2] }])).rejects.toThrow();
  const noKnowledge = await readAnswer(streamOf([], "none", "纯文本答复"), () => {});
  expect(noKnowledge.answer).toBe("纯文本答复");
  await expect(readAnswer(streamOf([], "keyword", "无依据回答"), () => {})).rejects.toThrow();
});
