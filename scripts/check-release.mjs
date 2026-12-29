#!/usr/bin/env node
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';

const root = fileURLToPath(new URL('../', import.meta.url));
const read = name => readFileSync(join(root, name), 'utf8');

// 以每次写入为单位，不遗漏后来又撤掉的文件。允许删除旧的测试材料。
export function unexpectedFiles(files) {
  const projectConfigs = new Set(['.env.example', 'admin-web/.env.pre', 'admin-web/.env.production']);
  return files.filter(name => !projectConfigs.has(name) && (
    /(?:^|\/)(?:\.env(?:\.[^/]+)?|\.npmrc|\.DS_Store|\.tmp|\.idea|\.vscode|node_modules|dist|target|coverage|__pycache__|id_rsa)(?:\/|$)/i.test(name)
    || /\.(?:pem|p12|pfx|key|jks|keystore|log|bak|swp|dump|sql\.gz|jar|class|sqlite3?)$/i.test(name)
  ));
}

// 同一截图集可以按不同语言调整顺序，但每张图必须有文件且只引用一次。
export function checkImages(chinese, english, tracked) {
  const expected = tracked.filter(file => /^docs\/images\/(?:client|admin)-[^/]+\.png$/.test(file)).sort();
  if (expected.length !== 24 || expected.filter(path => path.includes('/client-')).length !== 10) {
    throw new Error('产品截图应为员工端 10 张和管理端 14 张');
  }
  for (const body of [chinese, english]) {
    const found = [...body.matchAll(/!\[[^\]]*]\((?:\.\/)?(docs\/images\/[^)]+\.png)\)/g)].map(m => m[1]).sort();
    if (found.join('\n') !== expected.join('\n')) throw new Error('中英文截图缺漏、重复或引用未跟踪文件');
  }
  return expected.length;
}

// 检查交付目录中的实际正文，不能只看 Vite 配置。
export function verifyWeb(dir) {
  const files = readdirSync(dir, { recursive: true });
  if (files.some(name => /(?:^|[\\/])(?:testdata|__tests__)(?:[\\/]|$)|\.(?:pem|key|p12|pfx)$/i.test(name))) {
    throw new Error('Web 产物夹带测试材料或证书');
  }
  for (const name of ['index.html', 'LICENSE.txt', 'THIRD_PARTY_NOTICES.md', 'licenses/bundled-dependencies.txt']) {
    if (!statSync(join(dir, name)).size) throw new Error('产物缺少正文 ' + name);
  }
  for (const file of ['LICENSE', 'THIRD_PARTY_NOTICES.md', ...readdirSync(join(root, 'licenses')).map(n => 'licenses/' + n)]) {
    const target = join(dir, file === 'LICENSE' ? 'LICENSE.txt' : file);
    if (!readFileSync(target).equals(readFileSync(join(root, file)))) throw new Error('随附文件与源码不一致 ' + file);
  }
  // Vite 的两个入口分别挂在 /admin/ 和 /，清单存在时也要检查首屏脚本与样式。
  const html = readFileSync(join(dir, 'index.html'), 'utf8');
  const assets = [...html.matchAll(/\b(?:src|href)=["']([^"'?#]+\.(?:js|css))(?:[?#][^"']*)?["']/g)]
    .map(match => match[1].replace(/^\/(?:admin\/)?/, ''));
  if (!assets.some(file => file.endsWith('.js')) ||
      assets.some(file => !files.includes(file) || !statSync(join(dir, file)).isFile() || !statSync(join(dir, file)).size)) {
    throw new Error('Web 入口缺少脚本或样式资源');
  }
  const packages = readFileSync(join(dir, 'licenses/bundled-dependencies.txt'), 'utf8');
  if (!/^.+@\d+\.\d+\.\d+/m.test(packages) || /^(?:\[REVIEW\]|REVIEW)$/m.test(packages)) throw new Error('依赖许可待核实');
}

// 检查 Spring Boot 真正打入的库，防止测试工具通过其他模块的传递依赖重新进入生产包。
export function verifyRuntimeLibraries(entries) {
  const libraries = entries.filter(name => /^BOOT-INF\/lib\/[^/]+\.jar$/.test(name));
  if (!libraries.length) throw new Error('生产 JAR 缺少运行依赖');
  const testLibrary = /^BOOT-INF\/lib\/(?:spring-(?:boot-)?(?:starter-)?test|junit|mockito|assertj|awaitility|hamcrest|opentest4j|jsonassert|xmlunit|byte-buddy-agent)-/;
  if (libraries.some(name => testLibrary.test(name))) throw new Error('生产 JAR 夹带测试依赖');
}

// 子进程的原始输出可能含本机配置或会话值，失败时仅汇报步骤。
function run(label, command, args, capture = false) {
  try {
    const result = execFileSync(command, args, { cwd: root, stdio: ['ignore', 'pipe', 'pipe'], encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
    if (!capture) console.log('通过 ' + label);
    return result;
  } catch (error) {
    throw new Error(label + (error.code === 'ENOENT' ? ' 缺少 ' + command : ' 失败，请在隔离环境复核'));
  }
}

// 只读本地远程跟踪分支，绝不拉取、改写或推送。暂存验证后须对新 HEAD 再执行一次。
function main() {
  const { values } = parseArgs({ options: {
    base: { type: 'string', default: 'origin/main' }, staged: { type: 'boolean' },
    admin: { type: 'string' }, client: { type: 'string' }, jar: { type: 'string' },
  } });
  const git = (...args) => run('Git 范围检查', 'git', args, true);
  const base = git('rev-parse', '--verify', '--end-of-options', values.base + '^{commit}').trim();
  const head = git('rev-parse', 'HEAD').trim();
  git('merge-base', '--is-ancestor', base, head);
  const range = base + '..' + head;
  if (git('status', '--porcelain', '-z').split('\0').some(line => line && (!values.staged || !/^[AMD] /.test(line)))) {
    throw new Error('需要干净工作区。验收已暂存的独立批次时可用 --staged');
  }
  git('diff', '--check', base, '--');
  const touched = git('log', '--format=', '-z', '--no-renames', '--diff-filter=ACMRT', '--name-only', range).split('\0');
  if (values.staged) touched.push(...git('diff', '--cached', '--name-only', '--diff-filter=ACMRT', '--no-renames', '-z').split('\0'));
  const unexpected = unexpectedFiles([...new Set(touched.filter(Boolean))]);
  if (unexpected.length) throw new Error('待核查的敏感或无关路径共 ' + unexpected.length + ' 个，请先按提交复核');
  const paths = git('ls-files', '-z').split('\0');
  checkImages(read('README.md'), read('README.en.md'), paths);
  if (!paths.includes('admin-web/pnpm-lock.yaml')) throw new Error('缺少管理端锁文件');
  console.log('已检查 ' + base.slice(0, 12) + '..' + head.slice(0, 12) + '，共 ' + git('rev-list', '--count', range).trim() + ' 个提交');
  const scan = ['git', '--no-banner', '--no-color', '--redact=100'];
  if (base !== head) run('全部待发布提交的本地凭据扫描', 'gitleaks', [...scan, '--log-opts=' + range, '.']);
  if (values.staged) run('本批暂存区凭据扫描', 'gitleaks', [...scan, '--staged', '.']);
  run('员工端 MIT 边界', process.execPath, ['client/scripts/check-mit-compliance.mjs']);
  const tests = readdirSync(join(root, 'scripts')).filter(n => n.endsWith('.test.mjs')).map(n => 'scripts/' + n);
  run('范围、路径、配置、许可和桌面选取规则', process.execPath, ['--test', ...tests,
    'client/scripts/check-mit-compliance.test.mjs', 'client/scripts/fixture-directory.test.mjs',
    'client/apps/desktop/scripts/haoz-package.test.mjs']);
  for (const name of ['admin', 'client']) {
    if (!values[name]) continue;
    verifyWeb(resolve(values[name]));
    console.log('通过 Web 产物 ' + name);
  }
  if (values.jar) {
    const jar = resolve(values.jar);
    if (!existsSync(jar) || !jar.endsWith('.jar')) throw new Error('找不到应用 JAR');
    const names = run('JAR 文件列表', 'jar', ['tf', jar], true).split(/\r?\n/);
    verifyRuntimeLibraries(names);
    for (const file of ['LICENSE', 'THIRD_PARTY_NOTICES.md', ...readdirSync(join(root, 'licenses')).map(n => 'licenses/' + n)]) {
      if (!names.includes('META-INF/haoz/' + file)) throw new Error('应用 JAR 缺少 ' + file);
    }
    console.log('通过 JAR 内声明清单');
  }
  if (git('rev-parse', 'HEAD').trim() !== head) throw new Error('验收期间 HEAD 发生变化');
  if (!values.admin || !values.client || !values.jar) console.log('未提供的交付物未验收，源码检查不能替代构建及集成测试。');
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    main();
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
