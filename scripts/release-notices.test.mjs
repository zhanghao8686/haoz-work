import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { releaseNotices } from './release-notices.mjs';

const read = file => readFileSync(new URL('../' + file, import.meta.url), 'utf8');

test('双端 Web 产物含项目和上游原文，新增模块附带实际包许可', () => {
  const files = new Map();
  const file = new URL('../client/apps/app/node_modules/eventsource-parser/dist/index.js', import.meta.url);
  const hook = releaseNotices();
  hook.generateBundle.call({ emitFile: ({ fileName, source }) => files.set(fileName, source) }, {},
    { main: { type: 'chunk', modules: { [decodeURIComponent(file.pathname)]: {} } } });
  assert.equal(files.get('LICENSE.txt'), read('LICENSE'));
  assert.equal(files.get('licenses/OpenWork-MIT.txt'), read('client/LICENSES/MIT.txt'));
  assert.equal(files.get('licenses/Geist-OFL.txt'), read('client/apps/app/node_modules/@fontsource-variable/geist/LICENSE'));
  const packages = files.get('licenses/bundled-dependencies.txt');
  assert.ok(packages.includes('eventsource-parser@3.1.1'));
  assert.ok(packages.includes(read('client/apps/app/node_modules/eventsource-parser/LICENSE').trim()));
  assert.ok(!packages.includes(process.cwd()));
});

test('构建上下文、最终镜像和桌面资源均纳入声明', () => {
  const dockerignore = read('.dockerignore');
  for (const path of ['LICENSE', 'THIRD_PARTY_NOTICES.md', 'licenses/**']) {
    assert.ok(dockerignore.split('\n').includes('!' + path), path);
  }
  for (const target of ['admin-web', 'backend']) assert.ok(read('deploy/Dockerfile.' + target).includes('COPY licenses '));
  assert.ok(read('backend/sa-admin/pom.xml').includes('META-INF/haoz'));
  assert.ok(read('client/apps/desktop/electron-builder.base.yml').includes('from: ../../../licenses'));
  for (const service of ['admin-web', 'client/apps/app']) assert.ok(read(service + '/vite.config.ts').includes('releaseNotices()'));
});

test('不准用无关版本的补充声明或受限演示依赖通过构建', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'haoz-licenses-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const pkg = join(dir, 'node_modules', 'fastdom');
  mkdirSync(pkg, { recursive: true });
  const bundle = { main: { type: 'chunk', modules: { [join(pkg, 'index.js')]: {} } } };
  const run = () => releaseNotices().generateBundle.call({ emitFile() {} }, {}, bundle);
  writeFileSync(join(pkg, 'package.json'), JSON.stringify({ name: 'fastdom', version: '1.0.12', license: 'MIT' }));
  assert.doesNotThrow(run);
  writeFileSync(join(pkg, 'package.json'), JSON.stringify({ name: 'fastdom', version: '9.0.0', license: 'MIT' }));
  assert.throws(run, /缺少随附许可/);
  writeFileSync(join(pkg, 'package.json'), JSON.stringify({ name: 'remotion', version: '4.0.520' }));
  assert.throws(run, /复核分发许可/);
});

test('员工端随包提供 noVNC 的对应源码、全部引用许可和第三方署名', () => {
  const dir = 'client/packages/remote-desktop/node_modules/@novnc/novnc/';
  const entry = new URL('../' + dir + 'core/rfb.js', import.meta.url);
  const files = new Map();
  releaseNotices().generateBundle.call({ emitFile: ({ fileName, source }) => files.set(fileName, source) }, {},
    { main: { type: 'chunk', modules: { [decodeURIComponent(entry.pathname)]: {} } } });
  const packages = files.get('licenses/bundled-dependencies.txt');
  assert.ok(packages.includes('https://registry.npmjs.org/@novnc/novnc/-/novnc-1.7.0.tgz'));
  for (const path of ['AUTHORS', 'docs/LICENSE.MPL-2.0', 'docs/LICENSE.BSD-2-Clause',
    'docs/LICENSE.BSD-3-Clause', 'docs/LICENSE.OFL-1.1', 'vendor/pako/LICENSE']) {
    assert.ok(packages.includes(read(dir + path).trim()), path);
  }
  const attribution = read(dir + 'core/crypto/des.js').split('*/')[0];
  assert.ok(packages.includes(attribution + '*/'));
  assert.ok(!packages.includes('eslint-disable comma-spacing'));
});

test('旧版单一 licenses 声明可识别，只有正文或来源变更必须重新核实', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'haoz-license-review-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const pkg = join(dir, 'node_modules', 'demo');
  mkdirSync(pkg, { recursive: true });
  const bundle = { main: { type: 'chunk', modules: { [join(pkg, 'entry.js')]: {} } } };
  const run = () => releaseNotices().generateBundle.call({ emitFile() {} }, {}, bundle);
  writeFileSync(join(pkg, 'LICENSE'), 'test fixture');
  writeFileSync(join(pkg, 'package.json'), JSON.stringify({ name: 'demo', version: '1', licenses: [{ type: 'Apache-2.0' }] }));
  assert.doesNotThrow(run);
  writeFileSync(join(pkg, 'package.json'), JSON.stringify({ name: 'khroma', version: '2.1.0' }));
  assert.throws(run, /复核分发许可/);
});
