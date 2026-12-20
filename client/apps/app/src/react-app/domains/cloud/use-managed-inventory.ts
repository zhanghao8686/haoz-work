import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useRef, useSyncExternalStore } from "react";
import { invalidateManagedInventory, readManagedInventory, refreshDesktopCloudSync, subscribeManagedInventory } from "@/app/cloud/desktop-cloud-sync";
import { readDenSettings } from "@/app/lib/den";
import type { OpenworkServerClient } from "@/app/lib/openwork-server";
import { subscribeCloudProviderSyncTriggers } from "./use-cloud-provider-auto-sync";

export const InventoryEgress = createContext(false);

/** 工作区复用已有登录、前台和重连事件，切换主体先清空再加载。 */
export function useManagedInventory(input: {
  client?: OpenworkServerClient | null;
  workspaceId?: string | null;
  organizationId?: string | null;
  userId?: string | null;
  open: boolean;
}) {
  const allowed = useContext(InventoryEgress);
  const inventory = useSyncExternalStore(subscribeManagedInventory, readManagedInventory);
  const { userId, organizationId, workspaceId, open } = input;
  const client = useRef(input.client);
  const { authToken, activeOrgId, baseUrl, apiBaseUrl } = readDenSettings();
  const enabled = Boolean(allowed && userId && authToken && organizationId && organizationId === activeOrgId
    && workspaceId && input.client);
  useLayoutEffect(() => { client.current = input.client; }, [input.client]);

  const refresh = useCallback(async () => {
    const settings = readDenSettings();
    if (!enabled || settings.authToken !== authToken || settings.activeOrgId !== organizationId ||
      settings.baseUrl !== baseUrl || settings.apiBaseUrl !== apiBaseUrl) {
      invalidateManagedInventory("signed_out");
      return;
    }
    await refreshDesktopCloudSync({
      openworkClient: client.current, workspaceId, userId: userId!, fresh: true,
    }).catch(() => null);
  }, [enabled, authToken, baseUrl, apiBaseUrl, organizationId, workspaceId, userId]);

  useLayoutEffect(() => {
    const offline = () => invalidateManagedInventory("offline");
    void refresh();
    window.addEventListener("offline", offline);
    const unsubscribe = enabled && subscribeCloudProviderSyncTriggers({
      windowTarget: window, documentTarget: document, minResumeIntervalMs: 0,
      isDocumentVisible: () => document.visibilityState === "visible", sync: refresh,
    });
    return () => {
      if (unsubscribe) unsubscribe();
      window.removeEventListener("offline", offline);
      invalidateManagedInventory("signed_out");
    };
  }, [enabled, refresh]);

  useEffect(() => {
    if (open) void refresh();
  }, [open, refresh]);
  return { inventory, refresh };
}
