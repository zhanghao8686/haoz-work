/** 两组已按时间排列的展示项线性合并，不把外部内容塞进个人消息对象。 */
export function mergeTimeline<T, U extends { createdAt: number }>(items: T[], extra: U[], time: (item: T) => number | null): (T | U)[] {
  if (!extra.length) return items;
  const result: (T | U)[] = [];
  let i = 0;
  for (const item of items) {
    const at = time(item);
    while (at !== null && i < extra.length && extra[i]!.createdAt < at) result.push(extra[i++]!);
    result.push(item);
  }
  return result.concat(extra.slice(i));
}
