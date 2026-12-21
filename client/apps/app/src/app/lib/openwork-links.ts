import { normalizeDenBaseUrl, readDenBootstrapConfig } from "./den";
import { normalizeOrganizationServerInput } from "./organization-server-input";

export type DenAuthDeepLink = {
  grant: string;
  denBaseUrl: string;
};

export type ConnectDeepLink = {
  rawUrl: string;
  key: string;
};

export type ChatDeepLink = {
  prompt: string;
  connector: string | null;
  key: string;
};

const CHAT_DEEP_LINK_PROMPT_MAX_LENGTH = 4000;
const CHAT_DEEP_LINK_CONNECTOR_MAX_LENGTH = 80;

function isSupportedDeepLinkProtocol(protocol: string): boolean {
  const normalized = protocol.toLowerCase();
  return normalized === "openwork:"
    || normalized === "haoz-work:"
    || normalized === "openwork-dev:"
    || normalized === "https:"
    || normalized === "http:";
}

/** 旧版回跳不带服务地址，沿用当前企业配置；显式地址交给原有切换确认流程。 */
export function parseDenAuthDeepLink(rawUrl: string): DenAuthDeepLink | null {
  let url: URL;
  try {
    url = new URL(rawUrl);
  } catch {
    return null;
  }

  const protocol = url.protocol.toLowerCase();
  if (!isSupportedDeepLinkProtocol(protocol) || url.username || url.password || url.hash) {
    return null;
  }

  const routeHost = url.hostname.toLowerCase();
  const routePath = url.pathname.replace(/^\/+/, "").toLowerCase();
  if (protocol === "http:" || protocol === "https:") {
    if (routeHost !== "den-auth" && routePath.split("/").filter(Boolean).at(-1) !== "den-auth") return null;
  } else if (url.port || !((routeHost === "den-auth" && !routePath)
    || (routeHost === "auth" && routePath === "callback"))) {
    return null;
  }

  const grants = url.searchParams.getAll("grant");
  const addresses = url.searchParams.getAll("denBaseUrl");
  if (grants.length !== 1 || addresses.length > 1) return null;
  const grant = grants[0].trim();
  const denBaseUrl = normalizeDenBaseUrl(addresses[0] ?? readDenBootstrapConfig().baseUrl);
  if (!grant || !denBaseUrl || !normalizeOrganizationServerInput(denBaseUrl)) return null;
  const destination = new URL(denBaseUrl);
  if (destination.search || destination.hash) return null;

  return {
    grant,
    denBaseUrl,
  };
}

export function parseConnectDeepLink(rawUrl: string): ConnectDeepLink | null {
  let url: URL;
  try {
    url = new URL(rawUrl);
  } catch {
    return null;
  }

  const protocol = url.protocol.toLowerCase();
  if (protocol !== "openwork:" && protocol !== "openwork-dev:") {
    return null;
  }

  const routeHost = url.hostname.toLowerCase();
  const routePath = url.pathname.replace(/^\/+/, "").toLowerCase();
  const routeSegments = routePath.split("/").filter(Boolean);
  const routeTail = routeSegments[routeSegments.length - 1] ?? "";
  if (routeHost !== "connect" && routePath !== "connect" && routeTail !== "connect") {
    return null;
  }

  const token = url.searchParams.get("token")?.trim() ?? "";
  const code = url.searchParams.get("code")?.trim() ?? "";
  const apiBaseUrl = url.searchParams.get("apiBaseUrl")?.trim() ?? "";
  const signed = Boolean(token) && !code && !apiBaseUrl;
  const exchange = !token && /^[A-Za-z0-9_-]{24,128}$/.test(code) && Boolean(apiBaseUrl);
  if (!signed && !exchange) {
    return null;
  }

  return { rawUrl, key: signed ? `signed:${token}` : `exchange:${apiBaseUrl}:${code}` };
}

export function parseChatDeepLink(rawUrl: string): ChatDeepLink | null {
  let url: URL;
  try {
    url = new URL(rawUrl);
  } catch {
    return null;
  }

  const protocol = url.protocol.toLowerCase();
  if (protocol !== "openwork:" && protocol !== "openwork-dev:") {
    return null;
  }

  const routeHost = url.hostname.toLowerCase();
  const routePath = url.pathname.replace(/^\/+/, "").toLowerCase();
  const routeSegments = routePath.split("/").filter(Boolean);
  const routeTail = routeSegments[routeSegments.length - 1] ?? "";
  if (routeHost !== "chat" && routePath !== "chat" && routeTail !== "chat") {
    return null;
  }

  const prompt = (url.searchParams.get("prompt") ?? "").trim().slice(0, CHAT_DEEP_LINK_PROMPT_MAX_LENGTH);
  const connector = (url.searchParams.get("connector") ?? "")
    .trim()
    .replace(/[\[\]\n\r]/g, "")
    .slice(0, CHAT_DEEP_LINK_CONNECTOR_MAX_LENGTH);
  if (!prompt && !connector) {
    return null;
  }

  return {
    prompt,
    connector: connector || null,
    key: `chat:${connector}:${prompt}`,
  };
}
