import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { summarize } from './pilot-metrics.mjs';

const sample = { scenario: 'A08', run: 'run1', stage: 'turn', ms: 100, ok: true, attempts: 1 };
const charge = { scenario: 'A08', run: 'run1', attempt: 'a1', state: 'reconciled',
  tokens: 8, currency: 'CNY', cost: '0.100001' };

test('按场景和阶段汇总，偶数中位数和最近秩 P95 包含失败请求', () => {
  const rows = Array.from({ length: 20 }, (_, index) => ({
    ...sample, run: 'r' + index, ms: 20 - index, ok: index > 0, attempts: 0,
  }));
  const result = summarize([...rows, { ...sample, scenario: 'A05', run: 'skill', attempts: 0 }]);
  assert.deepEqual(result.scenarios.A08.timings.turn,
    { count: 20, errors: 1, errorRate: 0.05, medianMs: 10.5, p95Ms: 19 });
  assert.ok(result.missingScenarios.includes('A02'));
  assert.ok(result.scenarios.A08.missingStages.includes('ingest'));
  assert.ok(!JSON.stringify(result).includes('skill'));
});

test('成本精确到六位，按币种区分估算、已核实、免费和待核实用量', () => {
  const rows = [{ ...sample, attempts: 5 }, charge, { ...charge, attempt: 'a2', cost: '0.200002' },
    { ...charge, attempt: 'a3', state: 'estimated', currency: 'USD', cost: '0.02' },
    { ...charge, attempt: 'a4', state: 'unmetered', cost: null, tokens: null },
    { ...charge, attempt: 'a5', state: 'confirmed_free', cost: '0' }];
  const result = summarize(rows).scenarios.A08;
  assert.equal(result.costs.CNY.reconciled, '0.300003');
  assert.equal(result.costs.USD.estimated, '0.020000');
  assert.equal(result.costs.CNY.pending, 1);
  assert.equal(result.costs.CNY.free, 1);
  assert.equal(result.costs.CNY.knownTokens, '24');
  assert.equal(result.unmatchedRuns, 0);
  assert.equal(summarize([sample]).scenarios.A08.unmatchedRuns, 1);
});

test('拒绝重复计费、孤立用量、异常数字和未知字段', () => {
  for (const rows of [[], [sample, sample], [charge], [sample, charge, charge], [sample, { ...charge, tokens: -1 }],
    [sample, { ...charge, cost: '0.0000001' }], [sample, { ...charge, state: 'confirmed_free' }],
    [{ ...sample, ms: -1 }], [{ ...sample, ms: Infinity }], [{ ...sample, raw: 'private' }],
    [{ ...sample, ok: 'true' }], [{ ...sample, scenario: 'A01' }], [{ ...sample, attempts: null }]]) {
    assert.throws(() => summarize(rows));
  }
});

test('命令行拒绝包含私有内容的输入，错误不回显输入值', () => {
  const script = fileURLToPath(new URL('./pilot-metrics.mjs', import.meta.url));
  for (const input of ['private text', JSON.stringify({ ...sample, email: 'private' })]) {
    const result = spawnSync(process.execPath, [script], { input, encoding: 'utf8' });
    assert.notEqual(result.status, 0);
    assert.equal(result.stdout, '');
    assert.doesNotMatch(result.stderr, /private/);
  }
});
