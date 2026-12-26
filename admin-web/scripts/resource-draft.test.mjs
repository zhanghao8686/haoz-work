import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { createDraft, writeRequest, decodeSkill } from '../src/views/business/openwork/resource/resource-draft.ts';

test('新建资源默认停用并指定空集，权限单独提交', () => {
  const draft = createDraft();
  assert.equal(draft.enabled, false);
  assert.deepEqual(draft.access, { mode: 'restricted', roles: [], userIds: [] });
  Object.assign(draft, { name: '出差', resourceKey: 'travel', description: '核对材料', content: '核对差旅' });
  const request = writeRequest(draft, 'edit', true);
  assert.equal(request.expectedRevision, '0');
  assert.equal(request.payload.kind, 'template');
  assert.equal(request.payload.access, undefined);
  assert.equal(request.access.mode, 'restricted');
});

test('无目录权限不提交用户清单，停用和单独改权限不能覆盖正文', () => {
  const draft = createDraft();
  Object.assign(draft, { id: 'res_1', revision: '9007199254740993', enabled: true });
  draft.access.userIds = ['usr_one'];
  const scope = writeRequest(draft, 'setAccess', false);
  assert.equal(scope.access.userIds, undefined);
  assert.equal(scope.expectedRevision, '9007199254740993');
  assert.equal(scope.payload, undefined);
  draft.access.mode = 'all_members';
  draft.access.roles = ['admin'];
  assert.deepEqual(writeRequest(draft, 'setAccess', true).access, { mode: 'all_members', roles: [], userIds: [] });
  assert.deepEqual(writeRequest(draft, 'disable', false), {
    id: 'res_1', resourceType: 'prompt', expectedRevision: '9007199254740993', action: 'disable',
  });
});

test('模板保留中文变量与选项默认值，空变量须明确修正', () => {
  const draft = createDraft();
  Object.assign(draft, { name: '差旅', resourceKey: 'travel', description: '材料', content: '凭据 {{票据}}' });
  draft.variables = [{ key: '票据', label: '凭据', type: 'select', options: ['发票', '两项'], defaultValue: '发票', required: true }];
  assert.deepEqual(writeRequest(draft, 'edit', true).payload.variables, draft.variables);
  draft.variables[0].key = ' ';
  assert.throws(() => writeRequest(draft, 'edit', true), /变量/);
});

test('插件和 MCP 的自定义配置原样保存，不按模板变量解析', () => {
  const payload = { kind: 'instruction', variables: { stage: 'demo' } };
  for (const resourceType of ['plugin', 'mcp']) {
    const draft = createDraft({ resourceType, resourceKey: 'demo', name: '示例', payload });
    assert.deepEqual(draft.variables, []);
    assert.deepEqual(writeRequest(draft, 'edit', false).payload, payload);
  }
});

test('文件导入只读单个合法 UTF-8 SKILL.md，拒绝压缩包与超限字节', async () => {
  assert.equal(await decodeSkill(new File(['规则'], 'SKILL.md')), '规则');
  await assert.rejects(decodeSkill(new File(['规则'], 'skill.zip')), /SKILL.md/);
  await assert.rejects(decodeSkill(new File(['文'.repeat(22000)], 'SKILL.md')), /64/);
  await assert.rejects(decodeSkill(new File([new Uint8Array([255])], 'SKILL.md')), /UTF-8/);
});
