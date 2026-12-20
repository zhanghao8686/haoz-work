import { z } from "zod";
import type { Citation } from "./knowledge-stream";

export const citationPage = z.object({
  citationId: z.string(), docNo: z.string(), sourceVersion: z.string(), fileName: z.string(), locator: z.string(),
  paragraphs: z.array(z.object({ locator: z.string(), text: z.string() })).min(1),
  highlightRanges: z.array(z.object({
    paragraph: z.number().int().nonnegative(), start: z.number().int().nonnegative(), end: z.number().int().positive(),
  })).length(1),
});

/** 每个引文只对应一个核验过的原句；前后端共同按 UTF-16 半开区间定位。 */
export function verifiedHighlight(page: z.infer<typeof citationPage>, hit: Citation) {
  const range = page.highlightRanges[0];
  if (!range || page.citationId !== hit.citationId || page.sourceVersion !== hit.sourceVersion
    || page.docNo !== hit.sourceVersion || page.locator !== hit.locator || page.fileName !== hit.fileName) return null;
  const para = page.paragraphs[range.paragraph];
  if (!para || para.locator !== hit.locator || range.end <= range.start || range.end > para.text.length
    || para.text.slice(range.start, range.end) !== hit.quote) return null;
  return range;
}
