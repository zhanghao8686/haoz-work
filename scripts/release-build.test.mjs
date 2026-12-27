import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync, readdirSync } from 'node:fs';
import { test } from 'node:test';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../', import.meta.url));
const read = file => readFileSync(join(root, file), 'utf8');

test('管理端清单、Git、构建上下文和镜像使用同一把锁', () => {
  const manifest = JSON.parse(read('admin-web/package.json'));
  assert.match(manifest.packageManager, /^pnpm@\d+\.\d+\.\d+$/);
  assert.ok(!manifest.dependencies['crypto-js'] && !manifest.devDependencies['@types/crypto-js']);
  assert.ok(read('.dockerignore').split('\n').includes('!admin-web/pnpm-lock.yaml'));
  const dockerfile = read('deploy/Dockerfile.admin-web');
  const sequence = ['corepack prepare ' + manifest.packageManager + ' --activate',
    'COPY admin-web/package.json admin-web/pnpm-lock.yaml ./', 'pnpm install --frozen-lockfile',
    'COPY admin-web/ ./', 'pnpm run typecheck', 'pnpm test', 'pnpm run build:prod'];
  let position = -1;
  for (const step of sequence) {
    assert.ok(dockerfile.indexOf(step) > position, step);
    position = dockerfile.indexOf(step);
  }
  assert.doesNotMatch(dockerfile, /--no-frozen-lockfile/);
  const lock = read('admin-web/pnpm-lock.yaml');
  // 弃用说明可含上游文档链接，下载源及导入项不得指向私有镜像或本地工作区。
  const sources = lock.replace(/^\s+deprecated:.*$/gm, '');
  assert.ok(!/(?:https?:\/\/(?!registry\.npmjs\.org\/)|(?:^|\s)(?:file|link):|_authToken)/m.test(sources), '检查管理端锁文件来源');
  const git = execFileSync('git', ['ls-files', '--error-unmatch', '--', 'admin-web/pnpm-lock.yaml'], { cwd: root, encoding: 'utf8' });
  assert.equal(git.trim(), 'admin-web/pnpm-lock.yaml');
});

test('后端 DAO 不使用多行 SQL 注解', () => {
  const files = readdirSync(join(root, 'backend'), { recursive: true })
    .filter(name => /[\\/]src[\\/]main[\\/]java[\\/].*Dao\.java$/.test(name));
  assert.ok(files.length > 0);
  for (const file of files) {
    const source = read(join('backend', file));
    assert.ok(!/@(?:Select|Insert|Update|Delete)\s*\((?:\s*"""|[^\n]*\n\s*"|[^\n]*"\s*\+\s*\n)/.test(source), file);
  }
});

test('记账、事务锁与设备裁剪都使用绑定参数的 XML 映射', () => {
  for (const [module, area, name, statements] of [
    ['gateway', 'usage', 'GwUsageLog', ['insertIdempotent', 'finish', 'budget']],
    ['gateway', 'quota', 'GwUsageLimitPolicy', ['lockPolicy', 'readPolicy', 'lockMember']],
    ['den', 'device', 'DenRemoteDeviceEvent', ['trimExcessEvents']],
  ]) {
    const path = 'backend/openwork-' + module + '/src/main/';
    const namespace = 'com.haoz.openwork.' + module + '.module.' + area + '.dao.' + name + 'Dao';
    const xml = read(path + 'resources/mapper/' + area + '/' + name + 'Mapper.xml');
    assert.ok(xml.includes('namespace="' + namespace + '"'));
    const dao = read(path + 'java/' + namespace.replaceAll('.', '/') + '.java');
    assert.doesNotMatch(dao, /@(?:Select|Insert|Delete|Update)\b/);
    assert.doesNotMatch(xml, /\$\{/);
    for (const id of statements) assert.ok(xml.includes('id="' + id + '"'), id);
  }
});
