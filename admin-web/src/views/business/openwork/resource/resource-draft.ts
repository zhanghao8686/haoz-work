export type ResourceType = 'prompt' | 'skill' | 'plugin' | 'mcp';
export type Action = 'edit' | 'setAccess' | 'enable' | 'disable';
export type Variable = {
  key: string;
  label: string;
  type: 'text' | 'select' | 'date';
  required: boolean;
  defaultValue?: string;
  options?: string[];
};
export type Access = { mode: 'restricted' | 'all_members'; roles: string[]; userIds?: string[] };
export type Resource = {
  id: string;
  resourceType: ResourceType;
  resourceKey: string;
  name: string;
  version: string;
  revision: string;
  enabled: boolean;
  kind?: string;
  scopeSummary?: string;
  legacyState?: string;
  hasSecret?: boolean;
};
export type Detail = Resource & {
  payload: {
    kind?: string;
    description?: string;
    content?: string;
    priority?: number;
    variables?: Variable[];
    example?: string;
    rawMarkdown?: string;
  };
  access?: Access;
};
export type Draft = ReturnType<typeof createDraft>;

/** 新建默认停用且无人获权；编辑只以服务端最新详情为基线。 */
export function createDraft(record?: Detail, resourceType: ResourceType = 'prompt') {
  const payload = record?.resourceType === 'prompt' || record?.resourceType === 'skill' ? record.payload : undefined;
  return {
    id: record?.id,
    resourceType: record?.resourceType ?? resourceType,
    resourceKey: record?.resourceKey ?? '',
    name: record?.name ?? '',
    version: record?.version ?? '1.0.0',
    revision: record?.revision ?? '0',
    enabled: record?.enabled ?? false,
    kind: payload?.kind === 'instruction' ? 'instruction' : 'template',
    description: payload?.description ?? '',
    content: payload?.content ?? '',
    priority: payload?.priority ?? 100,
    example: payload?.example ?? '',
    variables: (payload?.variables ?? []).map((v) => ({ ...v, options: v.options?.slice() })),
    rawMarkdown: payload?.rawMarkdown ?? '',
    access: {
      mode: record?.access?.mode ?? 'restricted',
      roles: record?.access?.roles.slice() ?? [],
      userIds: record?.access?.userIds?.slice() ?? [],
    },
    payloadText: JSON.stringify(record?.payload ?? {}, null, 2),
    secret: '',
  };
}

/** 不允许空白变量在序列化时被悄悄移除，选项按原始字符串逐个提交。 */
function variableRequest(variable: Variable) {
  const key = variable.key.trim();
  if (!key) throw new Error('请填写变量标识，或移除未使用的变量。');
  const options = variable.type === 'select' ? variable.options?.map((item) => item.trim()) : undefined;
  if (variable.type === 'select' && (!options?.length || options.some((item) => !item))) {
    throw new Error('请为单选变量填写可选项。');
  }
  return {
    key, label: variable.label?.trim() || key, type: variable.type, required: variable.required,
    defaultValue: variable.defaultValue || undefined, options,
  };
}

/** 只序列化当前类型的白名单字段，切换用途时不携带旧变量。 */
export function payloadFor(draft: Draft) {
  if (draft.resourceType === 'skill') {
    if (!draft.rawMarkdown.trim()) throw new Error('请先导入 SKILL.md。');
    return { schemaVersion: 1, kind: 'skill', rawMarkdown: draft.rawMarkdown, example: draft.example.trim() };
  }
  if (!draft.description.trim() || !draft.content.trim()) throw new Error('请填写用途和正文。');
  const prompt = { schemaVersion: 1, kind: draft.kind, description: draft.description.trim(), content: draft.content };
  return draft.kind === 'instruction'
    ? { ...prompt, priority: draft.priority }
    : { ...prompt, example: draft.example.trim(), variables: draft.variables.map(variableRequest) };
}

/** 无目录权限时省略 userIds，避免覆盖无权查看的已授权成员。 */
export function accessFor(draft: Draft, directory: boolean): Access {
  const { mode, roles, userIds } = draft.access;
  return {
    mode,
    roles: mode === 'restricted' ? [...roles] : [],
    ...(directory ? { userIds: mode === 'restricted' ? [...userIds] : [] } : {}),
  };
}

/** 权限与启停走最小写入，修订号始终保留字符串精度。 */
export function writeRequest(draft: Draft, action: Action, directory: boolean): Record<string, unknown> {
  const base = { id: draft.id, resourceType: draft.resourceType, expectedRevision: draft.revision };
  if (action === 'enable' || action === 'disable') return { ...base, action };
  const access = accessFor(draft, directory);
  if (action === 'setAccess') return { ...base, action, access };
  const info = {
    resourceType: draft.resourceType, resourceKey: draft.resourceKey.trim(), name: draft.name.trim(),
    version: draft.version.trim(), enabled: draft.enabled,
  };
  if (!info.resourceKey || !info.name || !info.version) throw new Error('请填写唯一标识、名称和版本。');
  if (draft.resourceType === 'plugin' || draft.resourceType === 'mcp') {
    let payload: unknown;
    try {
      payload = JSON.parse(draft.payloadText);
    } catch {
      throw new Error('配置必须是有效的 JSON 对象。');
    }
    if (!payload || Array.isArray(payload) || typeof payload !== 'object') throw new Error('配置必须是 JSON 对象。');
    return { ...info, payload, secret: draft.secret.trim() || undefined };
  }
  return { ...base, ...info, payload: payloadFor(draft), access };
}

/** 按字节检查大小并严格解码，防止乱码被当成有效步骤保存。 */
export async function decodeSkill(file: File) {
  if (file.name !== 'SKILL.md') throw new Error('仅接受单个 SKILL.md 文件。');
  if (file.size === 0 || file.size > 65536) throw new Error('请使用非空且不超过 64 KiB 的 SKILL.md。');
  const bytes = await file.arrayBuffer();
  try {
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  } catch {
    throw new Error('SKILL.md 必须使用 UTF-8 编码。');
  }
}
