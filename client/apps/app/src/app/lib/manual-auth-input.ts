import { parseDenAuthDeepLink } from "./openwork-links";

export type ManualAuthInput = {
  grant: string;
  baseUrl?: string;
};

/** 手动粘贴与自动回跳共用校验，普通登录码不携带切换服务器的指令。 */
export function parseManualAuthInput(value: string): ManualAuthInput | null {
  const embedded = /(?:haoz-work|openwork(?:-dev)?):\/\/(?:den-auth|auth\/callback)[^\s"'<>]*/i.exec(value)?.[0];
  const trimmed = (embedded ?? value).trim();
  if (/^(?:haoz-work|openwork(?:-dev)?):\/\//i.test(trimmed)) {
    const parsed = parseDenAuthDeepLink(trimmed);
    if (!parsed) return null;
    return new URL(trimmed).searchParams.has("denBaseUrl")
      ? { grant: parsed.grant, baseUrl: parsed.denBaseUrl }
      : { grant: parsed.grant };
  }
  return /^[A-Za-z0-9_-]{12,}$/.test(trimmed) ? { grant: trimmed } : null;
}
