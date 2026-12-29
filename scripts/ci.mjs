// 从同一 Git 检出执行 PR 检查。仅打印步骤摘要，保留敏感输出在子进程内。
import { execFileSync } from 'node:child_process';
import { readFileSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';

const root = fileURLToPath(new URL('../', import.meta.url));
const groups = ['backend', 'admin', 'client', 'deployment'];

// Git 使用 --no-renames 同时提供移出和移入路径。新目录默认走全量。
export function checksFor(files, all = false) {
  const areas = { 'admin-web': 'admin', client: 'client', backend: 'backend' };
  const sharedBuild = /(?:^|\/)(?:scripts\/|\.github\/|pom\.xml$|package\.json$|pnpm-(?:lock|workspace)\.yaml$|Dockerfile|[^/]+\.config\.[^/]+$)/;
  if (files.some(path => sharedBuild.test(path))) return groups;
  const selected = new Set(files.map(path => areas[path.split('/')[0]]));
  if (all || !files.length || [...selected].some(name => !groups.includes(name))) return groups;
  return groups.filter(name => selected.has(name));
}

// 只接收隔离脚本的固定诊断行，原始异常、请求和断言内容一律丢弃。
export function backendFailureDetails(output) {
  const safe = /^(?:阶段 (?:启动容器|等待就绪|初始化数据库|读取端口|Maven 回归|核对报告)|类别 (?:依赖解析|插件解析|编译失败|测试失败|构建配置|测试进程异常)|用例 [A-Za-z0-9_$]{1,100}Test(?:\.[A-Za-z0-9_$]{1,100})?)$/;
  const lines = output.split(/\r?\n/).filter(line => safe.test(line));
  return [...new Set(lines)].slice(0, 8).join('，');
}

// 只把已经脱敏的步骤摘要标到 PR，控制字符按 GitHub Actions 指令格式转义。
export function reportFailure(reason, actions) {
  if (!actions) return reason;
  return '::error::' + reason.replaceAll('%', '%25').replaceAll('\r', '%0D').replaceAll('\n', '%0A');
}

// 不转发异常正文。只提取工具返回的标识符、预定义诊断行和进程状态。
function failureDetails(label, bin, error) {
  const output = (error.stderr ?? '') + '\n' + (error.stdout ?? '');
  if (bin === 'scripts/test-backend-isolated.sh') return backendFailureDetails(output);
  const details = [];
  if (label === '员工端检查') {
    for (const match of output.matchAll(/^FAIL\s+[\d.]+s ([a-z-]{1,45})$/gm)) details.push(match[1]);
  }
  if (label === '员工端侧车 E2E') {
    const count = (output.match(/"ok":\s*true/g) ?? []).length;
    details.push('已通过 ' + count + ' 项');
    const failed = output.match(/"name":\s*"(workspace\.(?:setup|config)|provider\.mock\.start|health|session\.create|session\.command \(browser-setup\)|assert\.(?:built-in-browser-quickstart|no-tool-errors))",\s*"status":\s*"error"/);
    if (failed) details.push(failed[1]);
  }
  for (const match of output.matchAll(/\b(?:TS\d{4,5}|ERR_PNPM_[A-Z_]{1,60}|ENOSPC|ENOMEM|ECONNREFUSED|ETIMEDOUT|EACCES|SIGKILL)\b/g)) {
    details.push(match[0]);
  }
  for (const line of output.split(/\r?\n/)) {
    if (/^(?:演练命令 docker (?:build|compose)|恢复演练 (?:run|exec|stop)) 失败，退出码 \d+$/.test(line) ||
        /^(?:首次启动|撤下引导配置后重建|Maven 依赖清单生成失败，请单独排查构建环境。)$/.test(line) ||
        /^通过 (?:全部待发布提交的本地凭据扫描|员工端 MIT 边界|范围、路径、配置、许可和桌面选取规则|Web 产物 (?:admin|client))$/.test(line)) {
      details.push(line);
    }
  }
  if (error.signal) details.push(error.signal);
  if (error.status) details.push('退出码 ' + error.status);
  return [...new Set(details)].slice(0, 8).join('，');
}

// 不透传 Maven 配置、侧车会话或原始请求。失败时指明可单独重跑的步骤。
export function run(label, bin, args, dir = '.') {
  console.log('检查 ' + label);
  try {
    return execFileSync(bin, args, {
      cwd: join(root, dir), encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'],
      env: { ...process.env, CI: 'true', NO_COLOR: '1', PYTHONDONTWRITEBYTECODE: '1' },
      maxBuffer: 64 * 1024 * 1024,
    });
  } catch (error) {
    if (error.code === 'ENOENT') throw new Error(label + ' 缺少 ' + bin);
    const detail = failureDetails(label, bin, error);
    throw new Error(label + ' 失败' + (detail ? '（' + detail + '）' : '') + '，请在隔离环境单独复跑');
  }
}

// Node 测试运行器可能输出 TAP 或 spec 摘要。
export function requireTests(output) {
  if (!/^(?:#|ℹ) pass [1-9]\d*$/m.test(output) || !/^(?:#|ℹ) skipped 0$/m.test(output)) {
    throw new Error('缺少有效用例或存在跳过项');
  }
}

// 拒绝存在多个历史版本时任意选择第一个文件。
export function jarName(files) {
  const matches = files.filter(name => /^sa-admin-prod-.+\.jar$/.test(name));
  if (matches.length !== 1) throw new Error('需要唯一的生产 JAR');
  return matches[0];
}

// 从各自项目目录启动 pnpm，防止共用错误的包管理器版本。
function install(dir) {
  const { packageManager } = JSON.parse(readFileSync(join(root, dir, 'package.json')));
  if ('pnpm@' + run(dir + ' pnpm', 'pnpm', ['--version'], dir).trim() !== packageManager) {
    throw new Error(dir + ' 需要 ' + packageManager);
  }
  run(dir + ' 冻结安装', 'pnpm', ['install', '--frozen-lockfile', '--ignore-scripts',
    ...(dir === 'admin-web' ? ['--strict-peer-dependencies'] : [])], dir);
}

// 每个选中模块都有必验产物。跨模块的许可和桌面选取规则需要实际员工端依赖。
function verify() {
  const { values } = parseArgs({ options: {
    base: { type: 'string', default: 'origin/main' }, all: { type: 'boolean' },
  } });
  const git = (...args) => run('Git ' + args[0], 'git', args).trimEnd();
  const head = git('rev-parse', 'HEAD');
  const base = git('rev-parse', '--verify', '--end-of-options', values.base + '^{commit}');
  git('merge-base', '--is-ancestor', base, head);
  if (git('status', '--porcelain')) throw new Error('请使用干净的独立检出');
  const files = git('diff', '--name-only', '--no-renames', '-z', base, head, '--').split('\0').filter(Boolean);
  const selected = checksFor(files, values.all);
  const release = ['scripts/check-release.mjs', '--base', base];
  console.log('本次范围 ' + selected.join(', '));
  run('许可与模块报告单测', 'python3', ['-m', 'unittest', 'discover', '-s', 'scripts', '-p', 'test_*.py']);
  install('client');
  if (selected.includes('backend')) {
    const tests = run('PG17 与 Redis 隔离回归', 'scripts/test-backend-isolated.sh', []);
    if (!tests.includes('后端实际通过')) throw new Error('后端未报告运行结果');
    console.log(tests.trim());
    console.log(run('Maven 许可', 'python3', ['scripts/check-maven-licenses.py', '--inventory', '.tmp/maven-index.json']).trim());
    run('生产 JAR', 'mvn', ['-B', '-ntp', '-f', 'backend/pom.xml', 'clean', 'package', '-Pprod', '-DskipTests']);
    const target = 'backend/sa-admin/target';
    release.push('--jar', join(target, jarName(readdirSync(join(root, target)))));
  }
  if (selected.includes('admin')) {
    install('admin-web');
    requireTests(run('管理端单测', 'pnpm', ['test'], 'admin-web'));
    run('管理端类型', 'pnpm', ['run', 'typecheck'], 'admin-web');
    run('管理端构建', 'pnpm', ['run', 'build:prod'], 'admin-web');
    release.push('--admin', 'admin-web/dist');
  }
  if (selected.includes('client')) {
    const expected = JSON.parse(readFileSync(join(root, 'client/constants.json'))).opencodeVersion;
    if ('v' + run('侧车版本', 'opencode', ['--version']).trim() !== expected) throw new Error('需要 opencode ' + expected);
    run('Helm', 'helm', ['version', '--short']);
    const output = run('员工端检查', 'pnpm', ['run', 'check'], 'client');
    if (!/^ok\s+.+ api-contract$/m.test(output) || /^skip /m.test(output)) throw new Error('员工端检查未完整执行');
    run('员工端构建', 'pnpm', ['run', 'build:web'], 'client');
    const e2e = run('员工端侧车 E2E', 'pnpm', ['run', 'test:e2e'], 'client');
    if ((e2e.match(/"ok":\s*true/g) ?? []).length < 4) throw new Error('侧车 E2E 不完整');
    release.push('--client', 'client/apps/app/dist');
  }
  if (selected.includes('deployment')) {
    requireTests(run('生产编排集成', process.execPath, ['scripts/check-production-deployment.mjs', '--integration']));
  }
  console.log(run('源码、凭据、许可与实包', process.execPath, release).trim());
  if (selected.length === groups.length) {
    console.log(run('CycloneDX 清单与实包复核', 'python3',
      ['scripts/release_inventory.py', '--maven', '.tmp/maven-index.json']).trim());
    console.log(run('HTTPS 首装与重启', 'python3', ['scripts/production_smoke.py']).trim());
    console.log(run('PG17 联合恢复演练', 'python3', ['scripts/restore_drill.py']).trim());
  }
  if (git('rev-parse', 'HEAD') !== head) throw new Error('检查期间提交发生变化');
  console.log('检查通过 ' + head);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    verify();
  } catch (error) {
    console.error(reportFailure(error.message, process.env.GITHUB_ACTIONS === 'true'));
    process.exitCode = 1;
  }
}
