<template>
  <a-form-item label="资源类型" required>
    <a-select v-model:value="draft.resourceType" :disabled="!!draft.id" @change="clearPreview">
      <a-select-option value="prompt">提示词</a-select-option>
      <a-select-option value="skill">无脚本技能</a-select-option>
      <a-select-option value="plugin">插件</a-select-option>
      <a-select-option value="mcp">MCP 连接</a-select-option>
    </a-select>
  </a-form-item>
  <a-form-item v-if="draft.resourceType === 'prompt'" label="提示词用途" required>
    <a-radio-group v-model:value="draft.kind" :disabled="!!draft.id" @change="clearPreview">
      <a-radio value="template">员工可选模板</a-radio>
      <a-radio value="instruction">企业强制指令</a-radio>
    </a-radio-group>
  </a-form-item>
  <template v-if="draft.resourceType === 'skill'">
    <a-form-item label="导入无脚本技能" help="单个 UTF-8 编码的 SKILL.md，最大 64 KiB。导入仅解析文本。">
      <input type="file" accept=".md" aria-label="导入 SKILL.md" :disabled="busy" @change="readSkill" />
    </a-form-item>
    <a-form-item label="SKILL.md 正文" required>
      <a-textarea v-model:value="draft.rawMarkdown" :rows="7" placeholder="导入文件，或粘贴含 name、description 和步骤的正文"
        @input="clearPreview" />
    </a-form-item>
    <a-button :loading="busy" @click="checkSkill">解析并核对步骤</a-button>
    <section v-if="parsed" class="preview" aria-live="polite">
      <strong>{{ parsed.name }} · {{ parsed.version }}</strong>
      <p>{{ parsed.description }}</p>
      <ol><li v-for="(step, index) of parsed.steps" :key="index">{{ step }}</li></ol>
      <small v-if="parsed.sourceDigest">来源指纹 {{ parsed.sourceDigest }}</small>
    </section>
  </template>
  <div class="pair">
    <a-form-item label="唯一标识" required>
      <a-input v-model:value="draft.resourceKey" :maxlength="128" :disabled="!!draft.id" placeholder="如 travel-check" />
    </a-form-item>
    <a-form-item label="版本号" required>
      <a-input v-model:value="draft.version" :maxlength="32" placeholder="如 1.0.0" />
    </a-form-item>
  </div>
  <a-form-item label="展示名称" required>
    <a-input v-model:value="draft.name" :maxlength="128" placeholder="员工端显示的名称" />
  </a-form-item>
  <template v-if="draft.resourceType === 'prompt'">
    <a-form-item label="用途说明" required>
      <a-textarea v-model:value="draft.description" :maxlength="500" :rows="2" placeholder="适用场景与边界" />
    </a-form-item>
    <a-form-item v-if="draft.kind === 'instruction'" label="生效顺序" help="数值越小越先应用，同一资源每轮只应用一次。">
      <a-input-number v-model:value="draft.priority" :min="1" :max="9999" :precision="0" aria-label="生效顺序" />
    </a-form-item>
    <a-form-item label="提示词正文" required>
      <a-textarea v-model:value="draft.content" :rows="4" :maxlength="8000" show-count
        :placeholder="draft.kind === 'template' ? '如 核对{{城市}}的报销材料' : '仅对有权的受管请求生效，不支持变量'" />
    </a-form-item>
    <template v-if="draft.kind === 'template'">
      <fieldset v-for="(variable, i) of draft.variables" :key="i">
        <legend>变量 {{ i + 1 }}</legend>
        <div class="pair">
          <a-form-item label="变量标识" required>
            <a-input v-model:value="variable.key" placeholder="如 城市" />
          </a-form-item>
          <a-form-item label="展示标签">
            <a-input v-model:value="variable.label" placeholder="默认使用变量标识" />
          </a-form-item>
        </div>
        <div class="line">
          <a-radio-group v-model:value="variable.type" @change="variable.defaultValue = ''; samples[i] = ''">
            <a-radio value="text">文本</a-radio>
            <a-radio value="date">日期</a-radio>
            <a-radio value="select">单选</a-radio>
          </a-radio-group>
          <a-checkbox v-model:checked="variable.required">必填</a-checkbox>
          <a-button type="link" danger @click="draft.variables.splice(i, 1); samples.splice(i, 1)">移除</a-button>
        </div>
        <a-form-item v-if="variable.type === 'select'" label="可选项">
          <a-select v-model:value="variable.options" mode="tags" placeholder="逐个输入后按回车" :token-separators="[',', '，']" />
        </a-form-item>
        <div class="pair">
          <a-form-item label="默认值">
            <a-select v-if="variable.type === 'select'" v-model:value="variable.defaultValue" allow-clear
              :options="options(variable)" placeholder="无默认值" />
            <a-input v-else v-model:value="variable.defaultValue" :type="variable.type" :maxlength="2000" placeholder="无默认值" />
          </a-form-item>
          <a-form-item label="预览用样例">
            <a-select v-if="variable.type === 'select'" v-model:value="samples[i]" :options="options(variable)" allow-clear />
            <a-input v-else v-model:value="samples[i]" :type="variable.type" :maxlength="2000" placeholder="只用于本次预览" />
          </a-form-item>
        </div>
      </fieldset>
      <a-button :disabled="draft.variables.length >= 20" @click="addVariable">添加变量</a-button>
      <p v-if="draft.variables.length" class="note">预览优先使用样例或默认值。必填项留空时用示例文本、当日日期或首个选项演示。</p>
    </template>
  </template>
  <template v-if="draft.resourceType === 'skill' || (draft.resourceType === 'prompt' && draft.kind === 'template')">
    <a-form-item label="使用示例">
      <a-textarea v-model:value="draft.example" :rows="2" placeholder="说明如何使用这项资源" />
    </a-form-item>
  </template>
  <template v-if="draft.resourceType === 'plugin' || draft.resourceType === 'mcp'">
    <a-form-item label="配置载荷 (JSON)">
      <a-textarea v-model:value="draft.payloadText" :rows="6" />
    </a-form-item>
    <a-form-item label="关联密钥">
      <a-input-password v-model:value="draft.secret" autocomplete="new-password" placeholder="留空保留已有密钥" />
    </a-form-item>
  </template>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import dayjs from 'dayjs';
import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';
import { decodeSkill, payloadFor, type Draft, type Variable } from './resource-draft';

const props = defineProps<{ orgId: string }>();
const draft = defineModel<Draft>({ required: true });
const busy = defineModel<boolean>('busy', { required: true });
const issue = defineModel<string>('issue', { required: true });
const samples = ref<string[]>([]);
type Skill = { name: string; version: string; description: string; steps: string[]; sourceDigest: string };
const parsed = ref<Skill>();

/** 给单选变量的默认值和样例使用同一份选项。 */
function options(variable: Variable) {
  return (variable.options ?? []).map((value) => ({ value, label: value }));
}

/** 变量表单按正文中的占位符逐项声明。 */
function addVariable() {
  draft.value.variables.push({ key: '', label: '', type: 'text', required: true, options: [] });
}

/** 变更正文后不得继续显示旧的成功结果。 */
function clearPreview() {
  parsed.value = undefined;
  issue.value = '';
}

/** 服务端解析成功后才使用文件元信息。 */
async function parseSkill() {
  const { data } = await api.previewResource(props.orgId, { mode: 'skillImport', rawMarkdown: draft.value.rawMarkdown });
  if (!data.name || !data.steps?.length || data.valid === false) throw new Error('解析结果缺少名称或核对步骤。');
  parsed.value = data;
  if (!draft.value.id) {
    if (!draft.value.name) draft.value.name = data.name;
    if (draft.value.version === '1.0.0' && data.version) draft.value.version = data.version;
  }
  return data as Skill;
}

/** 导入或手动校验时保护当前输入，避免晚到的响应覆盖较新的文本。 */
async function checkSkill() {
  clearPreview();
  busy.value = true;
  try {
    await parseSkill();
  } catch (error) {
    issue.value = (error as { data?: { msg?: string } }).data?.msg || '请核对技能元信息和步骤后重试。';
  } finally {
    busy.value = false;
  }
}

/** 失败时清除上一次导入，避免把旧技能误认为刚选的文件。 */
async function readSkill(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file) return;
  clearPreview();
  input.value = '';
  draft.value.rawMarkdown = '';
  busy.value = true;
  try {
    draft.value.rawMarkdown = await decodeSkill(file);
    await checkSkill();
  } catch (error) {
    issue.value = (error as Error).message;
  } finally {
    busy.value = false;
  }
}

/** 预览只传示例值，示例不会被保存为默认值或进入实际对话。 */
async function preview() {
  const form = draft.value;
  if (form.resourceType === 'skill') {
    const skill = parsed.value || await parseSkill();
    if (!skill) throw new Error('技能尚未通过安全检查。');
    return [skill.name, skill.description, ...skill.steps].join('\n');
  }
  const payload = payloadFor(form);
  const values = Object.fromEntries(form.variables.map((variable, i) => {
    const sample = variable.type === 'date' ? dayjs().format('YYYY-MM-DD') :
      variable.type === 'select' ? variable.options?.[0] : '示例' + variable.key;
    return [variable.key.trim(), samples.value[i] || variable.defaultValue || (variable.required ? sample : '')];
  }));
  const { data } = await api.previewResource(props.orgId, { mode: 'template', payload, values: form.kind === 'instruction' ? {} : values });
  if (typeof data.renderedContent !== 'string') throw new Error('模板预览结果不完整。');
  return data.renderedContent;
}

defineExpose({ preview });
</script>

<style scoped lang="less">
.pair { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.line { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 10px; }
.preview, fieldset { background: #f7f8fa; padding: 12px; border: 0; margin: 12px 0; border-radius: 8px; overflow-wrap: anywhere; }
legend { font-size: 14px; font-weight: 600; margin: 0; }
.note, small { color: #656773; font-size: 12px; }
input[type="file"] { width: 100%; }
button + .pair, button + .ant-form-item { margin-top: 12px; }
@media (max-width: 520px) { .pair { grid-template-columns: minmax(0, 1fr); gap: 0; } }
</style>
