// 只汇总脱敏样本，不读取部署配置，不推断服务是否达标。
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const scenarios = ['A02', 'A08', 'A07', 'A03', 'A05', 'A06'];
const stages = ['ingest', 'retrieve', 'first_token', 'turn', 'sync', 'revoke'];
const pending = ['unverified', 'unmetered', 'unpriced'];
const unit = 1000000n;

// 只返回固定的错误分类，不把输入中的标识或未知字段拼进错误。
function requireValid(valid) {
  if (!valid) throw new Error('试点样本无效，请检查字段、数值、重复项及运行号关联');
}

// 运行号和请求号只用于内存关联。
function identifier(value) {
  return typeof value === 'string' && /^[A-Za-z0-9_-]{1,96}$/.test(value);
}

// 时长、次数和 Token 使用无损整数。
function count(value) {
  return Number.isSafeInteger(value) && value >= 0;
}

// 用十进制定点金额保留网关的六位精度。
function micros(value) {
  requireValid(typeof value === 'string' && /^(?:0|[1-9]\d{0,5})(?:\.\d{1,6})?$/.test(value));
  const [whole, fraction = ''] = value.split('.');
  return BigInt(whole) * unit + BigInt(fraction.padEnd(6, '0'));
}

// 输出固定六位，禁止通过浮点加总金额。
function money(amount) {
  return String(amount / unit) + '.' + String(amount % unit).padStart(6, '0');
}

// 将错误请求也纳入耗时分布，按最近秩计算 P95。
function timing(samples) {
  const sorted = samples.map(row => row.ms).sort((a, b) => a - b);
  const size = sorted.length;
  const errors = samples.filter(row => !row.ok).length;
  const middle = Math.floor(size / 2);
  const medianMs = size % 2 ? sorted[middle] : sorted[middle - 1] / 2 + sorted[middle] / 2;
  return { count: size, errors, errorRate: errors / size, medianMs, p95Ms: sorted[Math.ceil(size * 0.95) - 1] };
}

// 费用按实际尝试分别记账。待核实与已确认免费分列。
function charge(row, costs) {
  requireValid(typeof row.currency === 'string' && /^[A-Z]{3}$/.test(row.currency));
  const item = costs[row.currency] ??= { knownTokens: 0n, reconciled: 0n, estimated: 0n, pending: 0, free: 0 };
  requireValid(count(row.tokens) || (row.tokens === null && pending.includes(row.state)));
  if (row.tokens !== null) item.knownTokens += BigInt(row.tokens);
  if (pending.includes(row.state)) {
    requireValid(row.cost === null);
    item.pending++;
  } else if (row.state === 'confirmed_free') {
    requireValid(micros(row.cost) === 0n);
    item.free++;
  } else {
    requireValid(row.state === 'reconciled' || row.state === 'estimated');
    item[row.state] += micros(row.cost);
  }
}

// 每个运行号对应一个场景，每个计费尝试只接受最终一次导出的状态。
export function summarize(rows) {
  requireValid(Array.isArray(rows) && rows.length);
  const runs = new Map();
  const attempts = new Set();
  const result = { missingScenarios: [], scenarios: {} };
  for (const row of rows) {
    requireValid(row && scenarios.includes(row.scenario) && identifier(row.run));
    const run = runs.get(row.run) ?? { scenario: row.scenario, times: new Map(), billed: 0 };
    requireValid(run.scenario === row.scenario);
    runs.set(row.run, run);
    const group = result.scenarios[row.scenario] ??= { timings: {}, costs: {}, unmatchedRuns: 0 };
    if (Object.hasOwn(row, 'stage')) {
      requireValid(stages.includes(row.stage) && !run.times.has(row.stage) && count(row.ms) && typeof row.ok === 'boolean');
      requireValid(Object.keys(row).length === (row.stage === 'turn' ? 6 : 5));
      if (row.stage === 'turn') requireValid(count(row.attempts));
      run.times.set(row.stage, row);
      (group.timings[row.stage] ??= []).push(row);
    } else {
      requireValid(Object.keys(row).length === 7 && identifier(row.attempt) && !attempts.has(row.attempt));
      attempts.add(row.attempt);
      charge(row, group.costs);
      run.billed++;
    }
  }
  for (const run of runs.values()) {
    requireValid(run.times.size);
    if (run.times.has('turn') && run.times.get('turn').attempts !== run.billed) {
      result.scenarios[run.scenario].unmatchedRuns++;
    }
  }
  result.missingScenarios = scenarios.filter(name => !result.scenarios[name]);
  for (const group of Object.values(result.scenarios)) {
    group.missingStages = stages.filter(stage => !group.timings[stage]);
    for (const [stage, samples] of Object.entries(group.timings)) group.timings[stage] = timing(samples);
    for (const item of Object.values(group.costs)) {
      item.knownTokens = item.knownTokens.toString();
      item.reconciled = money(item.reconciled);
      item.estimated = money(item.estimated);
    }
  }
  return result;
}

// 采用标准输入，避免请求数据、运行标识和本地路径进入进程命令行。
if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    let input = '';
    process.stdin.setEncoding('utf8');
    for await (const chunk of process.stdin) input += chunk;
    const rows = input.split(/\r?\n/).filter(line => line.trim()).map(line => JSON.parse(line));
    console.log(JSON.stringify(summarize(rows), null, 2));
  } catch {
    console.error('试点样本无效，请核对 JSONL 格式、字段、数值及关联关系');
    process.exitCode = 1;
  }
}
