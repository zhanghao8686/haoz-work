import type { z } from "zod";
import type { promptSummary, skillSummary } from "@openwork/types/den/managed-resources";
import type {
  OpenWorkExtensionManifest,
  OpenWorkExtensionSourceFormat,
} from "../extensions";

export type DenSettings = {
  baseUrl: string;
  apiBaseUrl?: string;
  authToken?: string | null;
  activeOrgId?: string | null;
  activeOrgSlug?: string | null;
  activeOrgName?: string | null;
};

export type DenUser = {
  id: string;
  email: string;
  name: string | null;
};

export type DenPluginConfigObjectType =
  | "skill"
  | "agent"
  | "command"
  | "tool"
  | "mcp"
  | "hook"
  | "context"
  | "custom"
  | "workflow";

export type DenPluginConfigObjectVersion = {
  id: string;
  rawSourceText: string | null;
  normalizedPayloadJson: Record<string, unknown> | null;
  sourceRevisionRef: string | null;
  createdAt: string | null;
};

export type DenPluginConfigObject = {
  id: string;
  objectType: DenPluginConfigObjectType;
  title: string;
  description: string | null;
  currentFileName: string | null;
  currentFileExtension: string | null;
  currentRelativePath: string | null;
  status: string;
  updatedAt: string | null;
  latestVersion: DenPluginConfigObjectVersion | null;
};

export type DenPluginMembership = {
  id: string;
  pluginId: string;
  configObjectId: string;
  configObject?: DenPluginConfigObject;
};

export type DenOrgExtensionProjection = {
  id: string;
  name: string;
  description: string | null;
  sourceFormat: OpenWorkExtensionSourceFormat;
  manifest: OpenWorkExtensionManifest | null;
};

export type DenPluginCloudReadinessState = "ready" | "needs_signin" | "needs_admin_setup" | "desktop_only" | "not_synced";

export type DenPluginCloudReadinessConnection = {
  id: string | null;
  name: string;
  url: string;
  configObjectId?: string;
  serverName?: string;
  credentialMode?: "shared" | "per_member";
  connectedForMe?: boolean;
};

export type DenPluginCloudReadiness = {
  state: DenPluginCloudReadinessState;
  hasInstructional: boolean;
  connections: DenPluginCloudReadinessConnection[];
};

export type DenOrgPlugin = {
  id: string;
  name: string;
  description: string | null;
  status: string;
  memberCount: number;
  updatedAt: string | null;
  componentCounts: Record<string, number>;
  extension?: DenOrgExtensionProjection | null;
  cloudReadiness?: DenPluginCloudReadiness;
};

export type DenOrgMarketplace = {
  id: string;
  name: string;
  description: string | null;
  status: string;
  pluginCount: number;
  updatedAt: string | null;
};

export type DenOrgPluginResolved = {
  plugin: DenOrgPlugin;
  memberships: DenPluginMembership[];
  extension?: DenOrgExtensionProjection | null;
};

export type DenAssignedMarketplaceCapability = {
  configObjectId: string;
  marketplaceId: string | null;
  objectType: DenPluginConfigObjectType;
  pluginId: string;
};

export type DenMeLibraryPlugin = {
  id: string;
  name: string;
  description: string | null;
};

export type DenResourceSnapshotConfigItem = {
  configItemId: string;
  lastUpdatedAt: string;
};

export type DenResourceSnapshotPlugin = {
  pluginId: string;
  lastUpdatedAt: string;
  configItems: DenResourceSnapshotConfigItem[];
};

export type DenResourceSnapshotMarketplace = {
  lastUpdatedAt: string;
  plugins: DenResourceSnapshotPlugin[];
};

export type DenResourceSnapshot = {
  organizationId: string;
  orgMemberId: string;
  teamIds: string[];
  resources: {
    llmProviders: Record<string, string>;
    marketplaces: Record<string, DenResourceSnapshotMarketplace>;
  };
};

/** 企业资料只供当前会话使用，不能传给本地插件同步接口。 */
export type DenManagedResourceSnapshot = DenResourceSnapshot & {
  contract: "managed-v1";
  revision: string;
  resources: DenResourceSnapshot["resources"] & {
    prompts: Array<z.infer<typeof promptSummary>>;
    skills: Array<z.infer<typeof skillSummary>>;
    knowledgeBases: Array<{ id: string; kind: "kb"; name: string; revision: string }>;
  };
};
