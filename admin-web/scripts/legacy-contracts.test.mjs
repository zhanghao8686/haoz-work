import { strict as assert } from 'node:assert';
import { registerHooks } from 'node:module';
import { test } from 'node:test';
import { mergeColumn } from '../src/components/support/table-operator/smart-table-column-merge.ts';
import { buildMenuTableTree, filterMenuByQueryForm } from '../src/views/system/menu/menu-data-handler.ts';

test('列设置缺失时仍能渲染默认列，部分配置只覆盖已保存的属性', () => {
  const original = [{ dataIndex: 'name', title: '姓名', width: 160 }, { dataIndex: 'org', title: '组织' }];
  for (const settings of [undefined, null, []]) {
    const { newColumns, saveFlag } = mergeColumn(structuredClone(original), settings);
    assert.equal(saveFlag, false);
    assert.deepEqual(newColumns.map(column => [column.columnKey, column.showFlag]), [['name', true], ['org', true]]);
  }
  const merged = mergeColumn(original, [{ columnKey: 'org', sort: 0, showFlag: false }, { columnKey: 'name', width: 240 }]);
  assert.deepEqual(merged.newColumns.map(column => [column.columnKey, column.showFlag]), [['org', false], ['name', true]]);
  assert.equal(merged.newColumns[1].width, 240);
});

test('过滤菜单时区分未筛选和数值 0，缺少父菜单时仍可展示结果', () => {
  const items = [
    { menuId: 8, parentId: 0, menuName: '管理', disabledFlag: false },
    { menuId: 9, parentId: 8, menuName: '成员', disabledFlag: true },
  ];
  assert.equal(buildMenuTableTree(structuredClone(items))[0].children[0].menuId, 9);
  assert.deepEqual(filterMenuByQueryForm(items, { disabledFlag: 0 }), [items[0]]);
  assert.equal(buildMenuTableTree(filterMenuByQueryForm(items, { keywords: '成员' }))[0].menuId, 9);
});

test('查询员工时保留显式的启用和禁用条件，默认查询不加筛选', async () => {
  // 仅截取请求边界，直接调用员工选择器使用的 API，避免依赖浏览器和登录态。
  const stub = 'export function getRequest(url, params) { return { url, params } } export const postRequest = getRequest, postEncryptRequest = getRequest;';
  const hook = registerHooks({
    /** 用内存模块记录发送给请求封装的参数。 */
    resolve(specifier, context, nextResolve) {
      if (specifier === '/@/lib/axios') return { url: 'data:text/javascript,' + encodeURIComponent(stub), shortCircuit: true };
      return nextResolve(specifier, context);
    },
  });
  try {
    const { employeeApi } = await import('../src/api/system/employee-api.ts');
    for (const params of [undefined, { disabledFlag: false }, { disabledFlag: true }]) {
      assert.deepEqual(employeeApi.queryAll(params), { url: '/employee/queryAll', params });
    }
  } finally {
    hook.deregister();
  }
});
