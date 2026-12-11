import type { SessionCloudMcpMaintenanceState } from "./use-session-mcp-maintenance";
import { t } from "@/i18n";

export type OpenWorkConnectStateStatus = "available" | "missing" | "invalid" | "unreadable";

export type OpenWorkConnectStateSummary = {
  status: "ready" | "not_configured" | "disabled" | "unavailable";
  statusLabel: string;
  tone: "ready" | "neutral" | "error";
  stageLabel: string;
  recommendedAction: string;
};

export function resolveOpenWorkConnectStateSummary(
  status: OpenWorkConnectStateStatus,
  connectEnabled: boolean,
): OpenWorkConnectStateSummary {
  if (status === "missing") {
    return {
      status: "not_configured",
      statusLabel: t("connect.state_not_configured_label"),
      tone: "neutral",
      stageLabel: t("connect.state_not_configured_stage"),
      recommendedAction: t("connect.state_not_configured_action"),
    };
  }
  if (status === "invalid" || status === "unreadable") {
    return {
      status: "unavailable",
      statusLabel: t("connect.state_unavailable_label"),
      tone: "error",
      stageLabel: t("connect.state_unavailable_stage"),
      recommendedAction: t("connect.state_unavailable_action"),
    };
  }
  if (!connectEnabled) {
    return {
      status: "disabled",
      statusLabel: t("connect.state_disabled_label"),
      tone: "neutral",
      stageLabel: t("connect.state_disabled_stage"),
      recommendedAction: t("connect.state_disabled_action"),
    };
  }
  return {
    status: "ready",
    statusLabel: t("connect.state_ready_label"),
    tone: "ready",
    stageLabel: t("connect.state_ready_stage"),
    recommendedAction: t("connect.state_ready_action"),
  };
}

export type OpenWorkConnectStatus = {
  state: "checking" | "ready" | "needs_attention";
  label: string;
  description: string;
};

export function openWorkConnectAttentionTitle(description: string): string {
  return `发现异常：${description}`;
}

export function resolveOpenWorkConnectStatus(
  signedIn: boolean,
  maintenance: SessionCloudMcpMaintenanceState | undefined,
): OpenWorkConnectStatus | null {
  if (!signedIn) return null;

  if (!maintenance || maintenance.status === "idle") {
    return {
      state: "ready",
      label: "已就绪",
      description: "已登录企业云端控制面，激活工作区后将自动检查已连接的受管服务工具。",
    };
  }

  if (maintenance.status === "ready") {
    return {
      state: "ready",
      label: "已就绪",
      description: "已连接的受管服务工具可用。",
    };
  }

  if (maintenance.status === "failed" || maintenance.status === "skipped") {
    return {
      state: "needs_attention",
      label: "需要关注",
      description: maintenance.issue?.message
        ?? "无法验证已连接的受管服务工具，请运行诊断查看详情。",
    };
  }

  return {
    state: "checking",
    label: "检查中",
    description: maintenance.status === "retrying"
      ? `正在恢复受管服务工具连接（${maintenance.attempt}/${maintenance.maxAttempts}）。`
      : "正在后台检查已连接的受管服务工具。",
  };
}
