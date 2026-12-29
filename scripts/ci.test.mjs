import { existsSync, readFileSync, readdirSync } from 'node:fs';
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { checksFor, requireTests, jarName, run, backendFailureDetails, reportFailure } from './ci.mjs';

test('单端只构建本端，跨目录移动同时覆盖旧路径与新路径', () => {
  assert.deepEqual(checksFor(['admin-web/src/a.ts']), ['admin']);
  assert.deepEqual(checksFor(['client/apps/a.ts']), ['client']);
  assert.deepEqual(checksFor(['client/apps/a.ts', 'admin-web/src/b.ts']), ['admin', 'client']);
  assert.ok(checksFor(['backend/sa-admin/src/App.java']).includes('backend'));
});

test('无差异、公共配置、SQL、工作流和发布候选均执行全套', () => {
  for (const files of [[], ['.github/workflows/verify.yml'], ['deploy/nginx.conf'], ['sql/x.sql'],
    ['scripts/ci.mjs'], ['backend/pom.xml'], ['client/package.json'], ['admin-web/vite.config.ts'], ['client/x', 'LICENSE'], ['new/path']]) {
    assert.deepEqual(checksFor(files), ['backend', 'admin', 'client', 'deployment']);
  }
  assert.equal(checksFor(['client/x'], true).length, 4);
});

test('拒绝未跑测试、跳过用例、伪成功和命令异常，错误不带子进程正文', () => {
  for (const value of ['', '# pass 0\n# skipped 0', 'ℹ pass 3\nℹ skipped 1', 'ok']) {
    assert.throws(() => requireTests(value));
  }
  requireTests('ℹ pass 5\nℹ skipped 0');
  requireTests('# pass 2\n# skipped 0');
  assert.throws(() => run('故障注入', process.execPath, ['-e', 'require("node:assert/strict").fail("private")']),
    error => error.message.includes('故障注入') && !error.message.includes('private'));
});

test('生产 JAR 必须唯一，不误用旧版、测试包或原始文件', () => {
  const jar = 'sa-admin-prod-1.0.jar';
  assert.equal(jarName([jar, jar + '.original']), jar);
  for (const files of [[], ['sa-admin-dev-1.jar'], [jar, 'sa-admin-prod-2.jar']]) {
    assert.throws(() => jarName(files));
  }
});

test('隔离回归失败只公开受控阶段、错误类别和测试名称', () => {
  const output = [
    'private raw output', '阶段 Maven 回归', '类别 依赖解析', '类别 依赖解析',
    '用例 ExampleTest.shouldWork', '用例 FooTest.shouldFail: private value',
    '类别 unknown', '阶段 连接 private', '::error::private',
  ].join('\n');
  assert.equal(backendFailureDetails(output), '阶段 Maven 回归，类别 依赖解析，用例 ExampleTest.shouldWork');
  assert.equal(backendFailureDetails('private failure'), '');
});

test('GitHub 在 PR 上显示脱敏失败阶段，换行和百分号不能产生第二条指令', () => {
  const reason = '构建失败 30%\r\n::warning::文本';
  assert.equal(reportFailure(reason, true), '::error::构建失败 30%25%0D%0A::warning::文本');
  assert.equal(reportFailure(reason, false), reason);
});

test('员工端失败只显示子检查名和错误码，不回显工作目录或断言', () => {
  const output = 'FAIL  67.3s typecheck\nprivate/path.ts(5,6): error TS2345: private';
  assert.throws(() => run('员工端检查', process.execPath, ['-e',
    'console.error(' + JSON.stringify(output) + ');process.exit(1)']),
  error => error.message.includes('typecheck') && error.message.includes('TS2345') && !error.message.includes('private'));
});

test('侧车失败标出具体步骤，不输出会话、模型响应和原始异常', () => {
  const output = JSON.stringify({ steps: [
    { name: 'health', status: 'ok' }, { name: 'session.command (browser-setup)', status: 'error', error: 'private' },
  ], stderr: 'private' });
  assert.throws(() => run('员工端侧车 E2E', process.execPath, ['-e',
    'console.error(' + JSON.stringify(output) + ');process.exit(1)']),
  error => error.message.includes('session.command (browser-setup)') && !error.message.includes('private'));
});

test('Corepack 在员工端子包执行嵌套命令时不得切换到另一版 pnpm', () => {
  const manifest = dir => JSON.parse(readFileSync(new URL('../client/' + dir + 'package.json', import.meta.url)));
  const expected = manifest('').packageManager;
  for (const name of ['apps', 'packages']) {
    for (const entry of readdirSync(new URL('../client/' + name + '/', import.meta.url), { withFileTypes: true })) {
      const dir = name + '/' + entry.name + '/';
      if (!entry.isDirectory() || !existsSync(new URL('../client/' + dir + 'package.json', import.meta.url))) continue;
      const actual = manifest(dir).packageManager;
      if (actual) assert.equal(actual, expected, dir);
    }
  }
});
