import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { checkImages, unexpectedFiles, verifyWeb } from './check-release.mjs';
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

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
