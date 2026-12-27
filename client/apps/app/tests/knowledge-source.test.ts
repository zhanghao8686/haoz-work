import { expect, test } from "bun:test";
import { citationPage, verifiedHighlight } from "../src/react-app/domains/session/knowledge/knowledge-source";

const hit = { citationId: "ref", sourceVersion: "v1", fileName: "同名.txt", locator: "第 4 段", number: 1, quote: "限额" };
const page = { ...hit, docNo: "v1", paragraphs: [{ locator: hit.locator, text: "限额𠮷限额" }],
  highlightRanges: [{ paragraph: 0, start: 4, end: 6 }] };

test("按 UTF-16 半开区间高亮相同句子的第二处，不按内容查找", () => {
  const parsed = citationPage.parse(page);
  expect(verifiedHighlight(parsed, hit)).toEqual({ paragraph: 0, start: 4, end: 6 });
  for (const change of [{ docNo: "v2" }, { citationId: "other" }, { sourceVersion: "v2" },
    { locator: "第 5 段" }, { paragraphs: [{ locator: hit.locator, text: "其他内容" }] }]) {
    expect(verifiedHighlight({ ...parsed, ...change }, hit)).toBeNull();
  }
  expect(citationPage.safeParse({ ...page, highlightRanges: [] }).success).toBe(false);
  expect(verifiedHighlight({ ...parsed, highlightRanges: [{ paragraph: 0, start: 4, end: 7 }] }, hit)).toBeNull();
});
