import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { checkImages, unexpectedFiles, verifyRuntimeLibraries, verifyWeb } from './check-release.mjs';
import { cpSync, mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

test('生产 JAR 拒绝测试框架和调试代理，保留业务依赖及文件名相近的正常库', () => {
  const libs = ['spring-boot-test-3.5.4', 'spring-boot-test-autoconfigure-3.5.4', 'spring-test-6.2.9',
    'junit-jupiter-api-5.12.2', 'junit-platform-engine-1.12.2', 'mockito-core-5.17.0',
    'assertj-core-3.27.3', 'byte-buddy-agent-1.17.6'];
  const runtime = ['BOOT-INF/lib/byte-buddy-1.17.6.jar', 'BOOT-INF/lib/spring-boot-3.5.4.jar'];
  verifyRuntimeLibraries(runtime);
  for (const lib of libs) {
    assert.throws(() => verifyRuntimeLibraries([...runtime, 'BOOT-INF/lib/' + lib + '.jar']), /测试依赖/);
  }
  assert.throws(() => verifyRuntimeLibraries([]), /运行依赖/);
});

test('即使后续删除也检查发布历史的凭据、私钥、编辑器文件和产物', () => {
  const files = ['.env', 'client/.env.local', 'docs/a.key.pem', 'nested/.DS_Store', 'admin-web/dist/app.js',
    'backend/sa-admin/target/demo.jar', '.idea/foo', 'dump.sql.gz', '.tmp/probe.md', 'test/debug.log'];
  assert.deepEqual(unexpectedFiles(files), files);
  assert.deepEqual(unexpectedFiles(['.env.example', 'admin-web/.env.production', 'admin-web/pnpm-lock.yaml',
    'client/apps/app/src/lib/main.ts', 'docs/images/admin-cost-review.png']), []);
});

test('双语文档必须展示同一批 PNG，不能用重复或漏图凑数', () => {
  const images = Array.from({ length: 24 }, (_, i) => 'docs/images/' + (i < 10 ? 'client-' : 'admin-') + i + '.png');
  const document = files => files.map(file => '![screen](' + file + ')').join('\n');
  assert.equal(checkImages(document(images), document(images.slice().reverse()), images), 24);
  assert.throws(() => checkImages(document(images), document([...images.slice(1), images[1]]), images));
  assert.throws(() => checkImages(document(images), document(images), images.slice(1)));
});

test('构建验收拒绝无清单、只有空文件或带测试证书的 Web 包', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'haoz-web-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  mkdirSync(join(dir, 'licenses'));
  for (const name of ['index.html', 'LICENSE.txt', 'THIRD_PARTY_NOTICES.md', 'licenses/bundled-dependencies.txt']) {
    writeFileSync(join(dir, name), '');
  }
  assert.throws(() => verifyWeb(dir));
  writeFileSync(join(dir, 'fixture.key.pem'), 'demo');
  assert.throws(() => verifyWeb(dir), /测试|证书/);
});

test('Web 验收拦截缺少实际入口资源和未复核的独立 REVIEW 行', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'haoz-web-check-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const root = new URL('../', import.meta.url);
  cpSync(new URL('licenses/', root), join(dir, 'licenses'), { recursive: true });
  for (const file of ['LICENSE', 'THIRD_PARTY_NOTICES.md']) {
    cpSync(new URL(file, root), join(dir, file === 'LICENSE' ? 'LICENSE.txt' : file));
  }
  writeFileSync(join(dir, 'index.html'), '<script type="module" src="/admin/app.js"></script>');
  const notice = join(dir, 'licenses/bundled-dependencies.txt');
  writeFileSync(notice, 'demo@1.0.0\nMIT\nDemo');
  assert.throws(() => verifyWeb(dir), /资源/);
  writeFileSync(join(dir, 'app.js'), 'export {}');
  verifyWeb(dir);
  writeFileSync(notice, 'demo@1.0.0\nREVIEW\nDemo');
  assert.throws(() => verifyWeb(dir), /许可/);
});
