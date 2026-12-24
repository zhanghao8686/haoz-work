<template>
  <div>
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="当前管理组织" class="smart-query-form-item">
          <a-select
            v-model:value="selectedOrgId"
            style="width: 280px"
            placeholder="请选择组织"
            @change="loadResources"
          >
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="资源类型" class="smart-query-form-item">
          <a-select v-model:value="filterType" style="width: 150px" allow-clear placeholder="全部类型">
            <a-select-option value="skill">技能（Skill）</a-select-option>
            <a-select-option value="plugin">插件（Plugin）</a-select-option>
            <a-select-option value="mcp">MCP 连接</a-select-option>
            <a-select-option value="prompt">提示词（Prompt）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item class="smart-query-form-item">
          <a-button type="primary" @click="openModal()">
            <template #icon><PlusOutlined /></template>
            新增受管资源
          </a-button>
          <a-button class="smart-margin-left10" @click="loadResources">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false" title="企业受管资源列表（下发至员工客户端，凭据密文托管）">
      <a-table
        size="small"
        :loading="loading"
        :dataSource="filteredList"
        :columns="columns"
        rowKey="id"
        bordered
        :pagination="{ pageSize: 15 }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'resourceType'">
            <a-tag :color="typeColor(record.resourceType)">{{ typeLabel(record.resourceType) }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'hasSecret'">
            <a-tag :color="record.hasSecret ? 'gold' : 'default'">
              {{ record.hasSecret ? '已加密托管' : '无凭据' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'enabled'">
            <a-tag :color="record.enabled ? 'green' : 'default'">
              {{ record.enabled ? '启用中' : '已停用' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate">
              <a-button type="link" size="small" @click="openModal(record)">编辑</a-button>
            </div>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal
      v-model:open="modalOpen"
      :title="editForm.isEdit ? '编辑受管资源' : '新增受管资源'"
      width="700px"
      :confirm-loading="saving"
      @ok="handleSave"
    >
      <a-form :model="editForm" :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="资源类型" required>
          <a-select v-model:value="editForm.resourceType" :disabled="editForm.isEdit">
            <a-select-option value="prompt">提示词 / 模板（Prompt）</a-select-option>
            <a-select-option value="skill">无脚本企业技能（Skill）</a-select-option>
            <a-select-option value="plugin">插件（Plugin）</a-select-option>
            <a-select-option value="mcp">MCP 连接</a-select-option>
          </a-select>
        </a-form-item>

        <!-- ===== 第二批：企业提示词无 JSON 结构化表单 ===== -->
        <template v-if="editForm.resourceType === 'prompt'">
          <a-form-item label="提示词类型" required>
            <a-radio-group v-model:value="promptForm.promptMode">
              <a-radio value="template">员工可选模板（填变量预览发送）</a-radio>
              <a-radio value="mandatory">企业强制指令（每次受管问答自动生效一次）</a-radio>
            </a-radio-group>
          </a-form-item>
          <a-form-item label="唯一标识" required>
            <a-input v-model:value="editForm.resourceKey" :disabled="editForm.isEdit" placeholder="例如：travel-self-check" />
          </a-form-item>
          <a-form-item label="标题" required>
            <a-input v-model:value="editForm.name" placeholder="例如：差旅报销自查模板" />
          </a-form-item>
          <a-form-item label="版本号 / 排序">
            <a-space>
              <a-input v-model:value="editForm.version" style="width: 140px" placeholder="1.0.0" />
              <a-input-number v-model:value="promptForm.sortOrder" :min="1" :max="9999" addon-before="顺序" />
            </a-space>
          </a-form-item>
          <a-form-item label="用途说明">
            <a-input v-model:value="promptForm.purpose" placeholder="简述适用场景" />
          </a-form-item>
          <a-form-item label="提示词正文" required>
            <a-textarea
              v-model:value="promptForm.content"
              :rows="4"
              placeholder="支持 {{变量标识}} 占位符，例如：我在 {{tripDate}} 去 {{city}} 出差..."
            />
          </a-form-item>
          <a-form-item label="使用示例">
            <a-input v-model:value="promptForm.example" placeholder="可选：给员工看的填写示例" />
          </a-form-item>
          <a-form-item v-if="promptForm.promptMode === 'template'" label="模板变量">
            <div v-for="(v, idx) in promptForm.variables" :key="idx" style="display: flex; gap: 6px; margin-bottom: 6px; flex-wrap: wrap;">
              <a-input v-model:value="v.key" style="width: 110px" placeholder="key(英文)" />
              <a-input v-model:value="v.label" style="width: 110px" placeholder="展示名称" />
              <a-select v-model:value="v.type" style="width: 90px">
                <a-select-option value="text">文本</a-select-option>
                <a-select-option value="date">日期</a-select-option>
                <a-select-option value="select">下拉</a-select-option>
              </a-select>
              <a-input v-if="v.type === 'select'" v-model:value="v.optionsText" style="width: 140px" placeholder="选项逗号分隔" />
              <a-input v-else v-model:value="v.defaultValue" style="width: 110px" placeholder="默认值" />
              <a-checkbox v-model:checked="v.required">必填</a-checkbox>
              <a-button type="link" danger size="small" @click="promptForm.variables.splice(idx, 1)">删</a-button>
            </div>
            <a-button size="small" @click="addPromptVariable">+ 添加变量</a-button>
          </a-form-item>
          <a-form-item label="可见范围">
            <a-radio-group v-model:value="scopeForm.visibility">
              <a-radio value="all_members">全组织成员可用</a-radio>
              <a-radio value="restricted">按角色/成员定向授权</a-radio>
            </a-radio-group>
            <div v-if="scopeForm.visibility === 'restricted'" style="margin-top: 8px; display: flex; flex-direction: column; gap: 6px;">
              <a-select v-model:value="scopeForm.roles" mode="multiple" placeholder="选择允许的角色">
                <a-select-option value="owner">组织所有者 (owner)</a-select-option>
                <a-select-option value="admin">管理员 (admin)</a-select-option>
                <a-select-option value="member">普通成员 (member)</a-select-option>
              </a-select>
              <a-input v-model:value="scopeForm.userIdsText" placeholder="指定成员 userId（逗号分隔，可选）" />
            </div>
          </a-form-item>
        </template>

        <!-- ===== 第三批：无脚本企业 Skill（SKILL.md 导入校验预览） ===== -->
        <template v-else-if="editForm.resourceType === 'skill'">
          <a-alert
            type="info"
            show-icon
            style="margin-bottom: 12px"
            message="仅允许导入无脚本规则型 SKILL.md（需包含 name、description 与至少 1 条核对步骤；自动拦截脚本代码块和未开放外部工具）。"
          />
          <a-form-item label="SKILL.md 正文" required>
            <a-textarea
              v-model:value="skillForm.rawMarkdown"
              :rows="8"
              placeholder="---&#10;name: 差旅报销合规核对&#10;version: 1.0.0&#10;description: 核对住宿限额与必备行程单&#10;tools: [kb_search]&#10;---&#10;1. 检索目标城市住宿限额并比对是否超标&#10;2. 核对是否缺少行程单并标出原文依据"
            />
            <div style="margin-top: 8px;">
              <a-button size="small" :loading="parsingSkill" @click="handleParseSkill">解析并核对无脚本规则</a-button>
            </div>
          </a-form-item>
          <a-form-item v-if="skillPreview" label="解析预览">
            <a-alert type="success" show-icon :message="`校验通过：${skillPreview.name} (v${skillPreview.version}) · 共 ${skillPreview.steps?.length || 0} 条核对步骤`">
              <template #description>
                <div>用途：{{ skillPreview.description }}</div>
                <ol style="margin: 4px 0 0 18px; padding: 0;">
                  <li v-for="(s, idx) in skillPreview.steps" :key="idx">{{ s }}</li>
                </ol>
              </template>
            </a-alert>
          </a-form-item>
          <a-form-item label="可见范围">
            <a-radio-group v-model:value="scopeForm.visibility">
              <a-radio value="all_members">全组织成员可用</a-radio>
              <a-radio value="restricted">按角色/成员定向授权</a-radio>
            </a-radio-group>
            <div v-if="scopeForm.visibility === 'restricted'" style="margin-top: 8px; display: flex; flex-direction: column; gap: 6px;">
              <a-select v-model:value="scopeForm.roles" mode="multiple" placeholder="选择允许的角色">
                <a-select-option value="owner">组织所有者 (owner)</a-select-option>
                <a-select-option value="admin">管理员 (admin)</a-select-option>
                <a-select-option value="member">普通成员 (member)</a-select-option>
              </a-select>
              <a-input v-model:value="scopeForm.userIdsText" placeholder="指定成员 userId（逗号分隔，可选）" />
            </div>
          </a-form-item>
        </template>

        <!-- ===== 其余类型沿用原 JSON 表单 ===== -->
        <template v-else>
          <a-form-item label="唯一标识" required>
            <a-input v-model:value="editForm.resourceKey" :disabled="editForm.isEdit" placeholder="例如：internal-jira-mcp" />
          </a-form-item>
          <a-form-item label="展示名称" required>
            <a-input v-model:value="editForm.name" placeholder="员工客户端看到的资源名称" />
          </a-form-item>
          <a-form-item label="版本号">
            <a-input v-model:value="editForm.version" placeholder="例如：1.0.0" />
          </a-form-item>
          <a-form-item label="配置载荷(JSON)">
            <a-textarea v-model:value="editForm.payloadText" :rows="6" placeholder='{"description": "说明", "content": "..."}' />
          </a-form-item>
          <a-form-item label="关联密钥(可选)">
            <a-input-password v-model:value="editForm.secret" placeholder="留空则不修改已有密钥；写入后 AES-256-GCM 加密存库" />
          </a-form-item>
        </template>

        <a-form-item label="是否启用">
          <a-switch v-model:checked="editForm.enabled" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref<string>('');
const filterType = ref<string | undefined>(undefined);
const loading = ref(false);
const resourceList = ref<any[]>([]);

const modalOpen = ref(false);
const saving = ref(false);
const editForm = reactive({
  isEdit: false,
  resourceType: 'prompt',
  resourceKey: '',
  name: '',
  version: '1.0.0',
  payloadText: '{}',
  secret: '',
  enabled: true,
});

const promptForm = reactive<{
  promptMode: 'mandatory' | 'template';
  sortOrder: number;
  purpose: string;
  content: string;
  example: string;
  variables: Array<{ key: string; label: string; type: string; required: boolean; defaultValue: string; optionsText: string }>;
}>({
  promptMode: 'template',
  sortOrder: 100,
  purpose: '',
  content: '',
  example: '',
  variables: [],
});

const skillForm = reactive({ rawMarkdown: '' });
const parsingSkill = ref(false);
const skillPreview = ref<any | null>(null);

const scopeForm = reactive<{ visibility: 'all_members' | 'restricted'; roles: string[]; userIdsText: string }>({
  visibility: 'all_members',
  roles: [],
  userIdsText: '',
});

function addPromptVariable() {
  promptForm.variables.push({ key: '', label: '', type: 'text', required: true, defaultValue: '', optionsText: '' });
}

async function handleParseSkill() {
  if (!skillForm.rawMarkdown.trim()) {
    message.warning('请先粘贴或输入 SKILL.md 内容');
    return;
  }
  parsingSkill.value = true;
  try {
    const res = await openworkAdminApi.parseScriptlessSkill(selectedOrgId.value, skillForm.rawMarkdown);
    skillPreview.value = res.data;
    message.success('无脚本安全校验通过');
  } catch (e: any) {
    skillPreview.value = null;
    message.error(e?.message || 'SKILL.md 校验未通过');
  } finally {
    parsingSkill.value = false;
  }
}

const columns = [
  { title: '类型', dataIndex: 'resourceType', width: 110 },
  { title: '唯一标识', dataIndex: 'resourceKey', width: 200 },
  { title: '展示名称', dataIndex: 'name', width: 180 },
  { title: '版本', dataIndex: 'version', width: 90 },
  { title: '凭据托管', dataIndex: 'hasSecret', width: 120 },
  { title: '状态', dataIndex: 'enabled', width: 90 },
  { title: '操作', dataIndex: 'action', width: 90 },
];

const filteredList = computed(() => {
  if (!filterType.value) return resourceList.value;
  return resourceList.value.filter((item) => item.resourceType === filterType.value);
});

function typeLabel(t: string) {
  const map: Record<string, string> = { skill: '技能', plugin: '插件', mcp: 'MCP', prompt: '提示词' };
  return map[t] || t;
}

function typeColor(t: string) {
  const map: Record<string, string> = { skill: 'blue', plugin: 'purple', mcp: 'cyan', prompt: 'green' };
  return map[t] || 'default';
}

async function loadOrgs() {
  const res = await openworkAdminApi.listOrgs();
  orgList.value = res.data || [];
  if (orgList.value.length > 0 && !selectedOrgId.value) {
    selectedOrgId.value = orgList.value[0].id;
    await loadResources();
  }
}

async function loadResources() {
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listResources(selectedOrgId.value);
    resourceList.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

function openModal(record?: any) {
  if (!selectedOrgId.value) {
    message.warning('请先选择组织');
    return;
  }
  skillPreview.value = null;
  if (record) {
    editForm.isEdit = true;
    editForm.resourceType = record.resourceType;
    editForm.resourceKey = record.resourceKey;
    editForm.name = record.name;
    editForm.version = record.version || '1.0.0';
    editForm.payloadText = JSON.stringify(record.payload || {}, null, 2);
    editForm.secret = '';
    editForm.enabled = Boolean(record.enabled);
    const p = record.payload || {};
    scopeForm.visibility = p.visibility === 'restricted' ? 'restricted' : 'all_members';
    scopeForm.roles = Array.isArray(p.roles) ? [...p.roles] : [];
    scopeForm.userIdsText = Array.isArray(p.userIds) ? p.userIds.join(',') : '';
    if (record.resourceType === 'prompt') {
      promptForm.promptMode = p.promptMode === 'mandatory' ? 'mandatory' : 'template';
      promptForm.sortOrder = Number(p.sortOrder) || 100;
      promptForm.purpose = p.purpose || '';
      promptForm.content = p.content || '';
      promptForm.example = p.example || '';
      promptForm.variables = Array.isArray(p.variables)
        ? p.variables.map((v: any) => ({
            key: v.key || '',
            label: v.label || '',
            type: v.type || 'text',
            required: Boolean(v.required),
            defaultValue: v.defaultValue || '',
            optionsText: Array.isArray(v.options) ? v.options.join(',') : '',
          }))
        : [];
    } else if (record.resourceType === 'skill') {
      skillForm.rawMarkdown = p.rawMarkdown || '';
    }
  } else {
    editForm.isEdit = false;
    editForm.resourceType = filterType.value || 'prompt';
    editForm.resourceKey = '';
    editForm.name = '';
    editForm.version = '1.0.0';
    editForm.payloadText = '{\n  "description": ""\n}';
    editForm.secret = '';
    editForm.enabled = true;
    promptForm.promptMode = 'template';
    promptForm.sortOrder = 100;
    promptForm.purpose = '';
    promptForm.content = '';
    promptForm.example = '';
    promptForm.variables = [];
    skillForm.rawMarkdown = '';
    scopeForm.visibility = 'all_members';
    scopeForm.roles = [];
    scopeForm.userIdsText = '';
  }
  modalOpen.value = true;
}

async function handleSave() {
  const userIds = scopeForm.userIdsText.split(/[,，]/).map((s) => s.trim()).filter(Boolean);
  saving.value = true;
  try {
    if (editForm.resourceType === 'prompt') {
      if (!editForm.name.trim() || !promptForm.content.trim()) {
        message.warning('请填写提示词标题与正文');
        return;
      }
      await openworkAdminApi.saveManagedPrompt(selectedOrgId.value, {
        resourceKey: editForm.resourceKey.trim() || undefined,
        name: editForm.name.trim(),
        version: editForm.version.trim() || '1.0.0',
        promptMode: promptForm.promptMode,
        sortOrder: promptForm.sortOrder,
        purpose: promptForm.purpose.trim(),
        content: promptForm.content,
        example: promptForm.example.trim(),
        variables: promptForm.variables
          .filter((v) => v.key.trim())
          .map((v) => ({
            key: v.key.trim(),
            label: v.label.trim() || v.key.trim(),
            type: v.type,
            required: v.required,
            defaultValue: v.defaultValue.trim() || undefined,
            options: v.type === 'select' ? v.optionsText.split(/[,，]/).map((s) => s.trim()).filter(Boolean) : undefined,
          })),
        visibility: scopeForm.visibility,
        roles: scopeForm.roles,
        userIds,
        enabled: editForm.enabled,
      });
      message.success('企业提示词已保存');
      modalOpen.value = false;
      await loadResources();
      return;
    }
    if (editForm.resourceType === 'skill') {
      if (!skillForm.rawMarkdown.trim()) {
        message.warning('请填写 SKILL.md 内容');
        return;
      }
      await openworkAdminApi.saveScriptlessSkill(selectedOrgId.value, {
        resourceKey: editForm.isEdit ? editForm.resourceKey : undefined,
        rawMarkdown: skillForm.rawMarkdown,
        visibility: scopeForm.visibility,
        roles: scopeForm.roles,
        userIds,
        enabled: editForm.enabled,
      });
      message.success('无脚本企业技能已通过校验并保存');
      modalOpen.value = false;
      await loadResources();
      return;
    }
    if (!editForm.resourceKey.trim() || !editForm.name.trim()) {
      message.warning('请填写唯一标识与展示名称');
      return;
    }
    let payloadObj: Record<string, any> = {};
    try {
      payloadObj = editForm.payloadText.trim() ? JSON.parse(editForm.payloadText) : {};
    } catch {
      message.error('配置载荷必须是合法的 JSON 对象');
      return;
    }
    await openworkAdminApi.upsertResource(selectedOrgId.value, {
      resourceType: editForm.resourceType,
      resourceKey: editForm.resourceKey.trim(),
      name: editForm.name.trim(),
      version: editForm.version.trim() || '1.0.0',
      payload: payloadObj,
      secret: editForm.secret.trim() ? editForm.secret.trim() : undefined,
      enabled: editForm.enabled,
    });
    message.success('受管资源已保存');
    modalOpen.value = false;
    await loadResources();
  } catch (e: any) {
    message.error(e?.message || '保存失败');
  } finally {
    saving.value = false;
  }
}

onMounted(loadOrgs);
</script>
