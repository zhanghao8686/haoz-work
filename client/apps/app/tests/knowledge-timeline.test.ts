import { expect, test } from "bun:test";
import { mergeTimeline } from "../src/components/chat/merge-timeline";

test("受管轮次只合入显示顺序，不改动个人消息和无时间戳的原顺序", () => {
  const personal = [{ at: 10 }, { at: null }, { at: 30 }];
  const entries = [{ createdAt: 20, key: "a" }, { createdAt: 35, key: "b" }];
  expect(mergeTimeline(personal, entries, v => v.at)).toEqual([personal[0], personal[1], entries[0], personal[2], entries[1]]);
  expect(mergeTimeline(personal, [], v => v.at)).toBe(personal);
  expect(mergeTimeline([], entries, () => null)).toEqual(entries);
  expect(personal.length).toBe(3);
});
