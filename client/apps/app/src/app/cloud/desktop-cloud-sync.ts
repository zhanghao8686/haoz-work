import {
  createDenClient,
  DenApiError,
  readDenSettings,
} from "../lib/den";
import type { DenManagedResourceSnapshot } from "../lib/den-types";
import { createInventoryRevisionGate, invalidateInventoryRevision } from "../../shared/inventory-revision";
import type {
  OpenworkDesktopCloudSyncChange,
  OpenworkDesktopCloudSyncResult,
  OpenworkDesktopCloudSyncState,
  OpenworkServerClient,
} from "../lib/openwork-server";

export type PendingCloudPluginChange = "modified" | "removed";

type InstalledCloudPluginLike = {
  updatedAt: string | null;
  files: Array<{ configObjectId: string; updatedAt: string | null }>;
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function readSyncChange(value: unknown): OpenworkDesktopCloudSyncChange | null {
  if (!isRecord(value)) return null;
  const id = typeof value.id === "string" ? value.id.trim() : "";
  const kind = value.kind === "new" || value.kind === "modified" || value.kind === "removed" ? value.kind : null;
  const resourceKind = value.resourceKind === "llmProvider" ||
    value.resourceKind === "marketplace" ||
    value.resourceKind === "plugin" ||
    value.resourceKind === "configItem"
    ? value.resourceKind
    : null;
  if (!id || !kind || !resourceKind) return null;
  return {
    id,
    kind,
    resourceKind,
    marketplaceId: typeof value.marketplaceId === "string" ? value.marketplaceId : undefined,
    pluginId: typeof value.pluginId === "string" ? value.pluginId : undefined,
    previousLastUpdatedAt: typeof value.previousLastUpdatedAt === "string" ? value.previousLastUpdatedAt : null,
    nextLastUpdatedAt: typeof value.nextLastUpdatedAt === "string" ? value.nextLastUpdatedAt : null,
    queuedAt: typeof value.queuedAt === "number" && Number.isFinite(value.queuedAt) ? value.queuedAt : 0,
  };
}

export function readPendingCloudSyncChanges(state: OpenworkDesktopCloudSyncState): OpenworkDesktopCloudSyncChange[] {
  return Object.values(state.entries).flatMap((entry) => {
    if (!isRecord(entry) || !Array.isArray(entry.pendingChanges)) return [];
    return entry.pendingChanges.flatMap((change) => {
      const parsed = readSyncChange(change);
      return parsed ? [parsed] : [];
    });
  });
}

export function derivePendingCloudPluginChanges(input: {
  changes: OpenworkDesktopCloudSyncChange[];
  installedPlugins: Record<string, InstalledCloudPluginLike>;
}): Record<string, PendingCloudPluginChange> {
  const pending: Record<string, PendingCloudPluginChange> = {};
  const markModified = (pluginId: string) => {
    if (pending[pluginId] !== "removed") pending[pluginId] = "modified";
  };

  for (const change of input.changes) {
    if (change.resourceKind === "plugin") {
      const installed = input.installedPlugins[change.id];
      if (!installed) continue;
      if (change.kind === "removed") {
        pending[change.id] = "removed";
      } else if (installed.updatedAt !== change.nextLastUpdatedAt) {
        markModified(change.id);
      }
      continue;
    }

    if (change.resourceKind !== "configItem") continue;
    const pluginId = change.pluginId?.trim() ?? "";
    const installed = pluginId ? input.installedPlugins[pluginId] : undefined;
    if (!installed) continue;
    const file = installed.files.find((entry) => entry.configObjectId === change.id) ?? null;
    if (change.kind === "removed") {
      if (file) markModified(pluginId);
    } else if (change.kind === "new") {
      if (!file) markModified(pluginId);
    } else if (file && file.updatedAt !== change.nextLastUpdatedAt) {
      markModified(pluginId);
    }
  }

  return pending;
}

let desktopCloudSyncQueue: Promise<void> = Promise.resolve();

type Unavailable = "offline" | "signed_out" | "checking" | "denied" | "incompatible" | "error";
type Inventory = { status: Unavailable; snapshot: null }
  | { status: "ready" | "unconfirmed"; snapshot: DenManagedResourceSnapshot };
type SyncInput = {
  openworkClient: OpenworkServerClient | null | undefined;
  workspaceId: string | null | undefined;
  userId?: string;
  fresh?: boolean;
};
const listeners = new Set<() => void>();
const gate = createInventoryRevisionGate();
let inventory: Inventory = { status: "signed_out", snapshot: null };
let generation = 0;
let scope = "";

/** 只向组件暴露展示状态和快照。 */
export function readManagedInventory(): Inventory {
  return inventory;
}

/** 订阅完整快照替换或失效。 */
export function subscribeManagedInventory(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

/** 原子更新，避免旧内容在错误态闪现。 */
function publish(next: Inventory) {
  inventory = next;
  listeners.forEach(listener => listener());
}

/** 清除快照并使旧身份的在途结果失效。 */
export function invalidateManagedInventory(status: Unavailable) {
  generation++;
  scope = "";
  gate.synced(null);
  invalidateInventoryRevision();
  publish({ status, snapshot: null });
}

/** 区分同组织的不同登录、服务地址和工作区。 */
function currentScope(workspaceId: string) {
  const { baseUrl, apiBaseUrl, activeOrgId, authToken } = readDenSettings();
  return JSON.stringify([baseUrl, apiBaseUrl, activeOrgId, authToken, workspaceId]);
}

/** 只有完整应用后才确认；临时故障只重试回执。 */
async function runDesktopCloudSync(input: SyncInput, workspaceId: string, epoch: number) {
  const current = () => {
    if (generation !== epoch) return false;
    if (scope === currentScope(workspaceId)) return true;
    invalidateManagedInventory("signed_out");
    return false;
  };
  if (!current() || !input.openworkClient) return null;
  const settings = readDenSettings();
  const orgId = settings.activeOrgId!;
  const den = createDenClient({ ...settings, token: settings.authToken });
  let result: OpenworkDesktopCloudSyncResult | null = null;
  let revision: string | null = null;
  let applying = false;
  try {
    if (input.fresh) invalidateInventoryRevision();
    const probe = await gate.check();
    if (!current()) return null;
    revision = probe.revision;
    const { organization, currentMember } = await den.getInventoryMember(orgId);
    if (!current()) return null;
    if (organization.id !== orgId || (input.userId && input.userId !== currentMember.userId)) {
      throw new DenApiError(403, "identity_changed", "请重新登录企业账号");
    }
    let snapshot = inventory.snapshot;
    if (!probe.skip || !snapshot || snapshot.orgMemberId !== currentMember.id) {
      publish({ status: "checking", snapshot: null });
      snapshot = await den.getResourceSnapshot(orgId);
      if (!current()) return null;
      if (snapshot.organizationId !== orgId || snapshot.orgMemberId !== currentMember.id) {
        throw new DenApiError(422, "invalid_snapshot", "企业清单与账号不一致");
      }
      revision = snapshot.revision;
      const { llmProviders, marketplaces } = snapshot.resources;
      applying = true;
      result = await input.openworkClient.syncDesktopCloud(workspaceId, {
        organizationId: orgId, orgMemberId: snapshot.orgMemberId, teamIds: snapshot.teamIds,
        resources: { llmProviders, marketplaces },
      });
      if (!current()) return null;
      applying = false;
      publish({ status: "unconfirmed", snapshot });
      gate.synced(snapshot.revision);
    } else if (inventory.status === "ready") {
      return null;
    }
    if (!current()) return null;
    try {
      await den.acknowledgeInventory(orgId, snapshot.revision, "applied");
      if (current()) publish({ status: "ready", snapshot });
    } catch (error) {
      if (error instanceof DenApiError && error.status < 500) throw error;
      // 未确认的快照在下一次核对修订后补报。
    }
    return current() ? result : null;
  } catch (error) {
    if (!current()) return null;
    const apiError = error instanceof DenApiError ? error : null;
    const unsupported = apiError?.code === "unsupported_contract";
    const denied = apiError && [401, 403].includes(apiError.status);
    invalidateManagedInventory(unsupported ? "incompatible" : denied ? "denied" : "error");
    if (revision && !denied && (applying || unsupported || apiError?.code === "invalid_snapshot")) {
      await den.acknowledgeInventory(orgId, revision, unsupported ? "incompatible" : "failed",
        unsupported ? "unsupported_contract" : applying ? "apply_failed" : "invalid_snapshot").catch(() => {});
    }
    throw error;
  }
}

/** 入队时捕获身份代次，避免在新账号下执行旧请求。 */
export function refreshDesktopCloudSync(input: SyncInput): Promise<OpenworkDesktopCloudSyncResult | null> {
  const workspaceId = input.workspaceId?.trim() ?? "";
  const settings = readDenSettings();
  const offline = typeof navigator !== "undefined" && navigator.onLine === false;
  if (offline || !settings.authToken?.trim() || !settings.activeOrgId?.trim()) {
    invalidateManagedInventory(offline ? "offline" : "signed_out");
    return Promise.resolve(null);
  }
  if (!input.openworkClient || !workspaceId) return Promise.resolve(null);
  const next = currentScope(workspaceId);
  if (scope !== next) {
    invalidateManagedInventory("checking");
    scope = next;
  }
  const epoch = generation;
  const run = desktopCloudSyncQueue.then(() => runDesktopCloudSync(input, workspaceId, epoch));
  desktopCloudSyncQueue = run.then(
    () => undefined,
    () => undefined,
  );
  return run;
}
