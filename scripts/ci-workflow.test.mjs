import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

const workflow = readFileSync(new URL('../.github/workflows/verify.yml', import.meta.url), 'utf8');

test('安装固定版本的 Helm 时必须验证下载摘要', () => {
  const helm = workflow.split('uses: azure/setup-helm@')[1]?.split('\n      - ')[0];
  assert.ok(helm?.includes('version: v3.17.3'));
  assert.ok(helm.includes('checksum-policy: required'));
});

test('PR 分别执行测试失败、整模块缺报和 Web 缺件的阻断验证', () => {
  for (const command of ['node --test scripts/ci.test.mjs',
    'python3 -B -m unittest discover -s scripts -p test_backend_reports.py',
    'node --test scripts/check-release.test.mjs']) {
    assert.ok(workflow.includes(command), command);
  }
});

test('根仓工作流只读且在 GitHub 托管机器运行，源码凭据不会留给 PR', () => {
  assert.match(workflow, /permissions:\s+contents: read/);
  assert.match(workflow, /runs-on: ubuntu-24\.04/);
  assert.match(workflow, /persist-credentials: false/);
  assert.doesNotMatch(workflow, /pull_request_target|self-hosted|secrets[.[]|: write|upload-artifact|continue-on-error/);
  const actions = [...workflow.matchAll(/uses:\s*(\S+)/g)];
  assert.ok(actions.length > 0);
  for (const [, action] of actions) assert.match(action, /@[a-f0-9]{40}$/);
});

test('PR 基线来自目标分支，主线和手动候选全量验收，必须使用完整提交历史', () => {
  assert.match(workflow, /fetch-depth: 0/);
  for (const input of ['pull_request:', 'push:', 'workflow_dispatch:', 'github.event.pull_request.base.sha',
    'github.event.before', 'inputs.base', 'node scripts/ci.mjs --base "\$BASE"', '--all']) {
    assert.ok(workflow.includes(input), input);
  }
  assert.doesNotMatch(workflow, /paths-ignore:|--staged|\|\| true/);
});
