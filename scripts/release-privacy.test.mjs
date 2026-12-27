import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { test } from 'node:test';

const root = new URL('../', import.meta.url);

/** 只检查发布边界，断言失败时不回显配置文件和凭据。 */
function read(file) {
  return readFileSync(new URL(file, root), 'utf8');
}

test('管理端预发、生产只访问同源管理 API', () => {
  for (const mode of ['pre', 'production']) {
    assert.ok(/^VITE_APP_API_URL=['"]?\/api['"]?$/m.test(read('admin-web/.env.' + mode)), mode);
  }
});

test('帮助中心保留内部反馈且不携带上游客服组件与二维码', () => {
  const help = read('admin-web/src/layout/components/side-help-doc/index.vue');
  assert.ok(help.includes('FeedbackModal') && !help.includes('ContactModal'));
  for (const file of ['layout/components/side-help-doc/components/contact-modal.vue',
    'views/system/home/ad-modal.vue', 'views/system/home/components/official-account-card.vue']) {
    assert.ok(!existsSync(new URL('admin-web/src/' + file, root)), file);
  }
  const assets = new URL('admin-web/src/assets/images/1024lab/', root);
  assert.ok(!existsSync(assets) || !readdirSync(assets).some(name => /wechat|gzh/i.test(name)));
});

test('所有 Spring 配置都禁用 Sa-Token 会话值日志', () => {
  for (const profile of ['dev', 'test', 'pre', 'prod']) {
    const yaml = read('backend/sa-base/src/main/resources/' + profile + '/sa-base.yaml');
    const section = yaml.split(/^sa-token:\s*$/m)[1]?.split(/^\S/m)[0] ?? '';
    assert.ok(/^\s+is-log:\s*false\s*$/m.test(section), profile);
    assert.ok(!/^\s+is-log:\s*true/m.test(yaml), profile);
  }
});

test('员工端不再分发旧控制面的开发凭据文件', () => {
  const files = execFileSync('git', ['ls-files', '--', 'client/.env.dev'], { cwd: root, encoding: 'utf8' });
  assert.equal(files, '');
});
