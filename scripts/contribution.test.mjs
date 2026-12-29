import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { test } from 'node:test';

const read = file => readFileSync(new URL('../' + file, import.meta.url), 'utf8');

test('两种语言均可进入根仓贡献指南和私密报告渠道', () => {
  for (const lang of ['README.md', 'README.en.md']) {
    assert.ok(read(lang).includes('(./CONTRIBUTING.md)'));
    assert.ok(read(lang).includes('(./SECURITY.md)'));
  }
  const policy = read('SECURITY.md');
  assert.match(policy, /\[([^\s]+@[^\s]+)\]\(mailto:\1\)/);
  assert.doesNotMatch(policy, /@example\.|security\/advisories\/new/);
  assert.match(policy, /main/);
});

test('工具链跟随项目清单，文档链接和独立检查入口存在', () => {
  const guide = read('CONTRIBUTING.md');
  for (const file of ['client/package.json', 'admin-web/package.json']) {
    assert.ok(guide.includes(JSON.parse(read(file)).packageManager));
  }
  assert.ok(guide.includes(JSON.parse(read('client/constants.json')).opencodeVersion));
  assert.ok(guide.includes('node scripts/ci.mjs --all --base origin/main'));
  for (const doc of [guide, read('SECURITY.md')]) {
    for (const [, path] of doc.matchAll(/\]\(\.\/([^#)]+)(?:#[^)]+)?\)/g)) {
      assert.ok(existsSync(new URL('../' + path, import.meta.url)), path);
    }
  }
});
