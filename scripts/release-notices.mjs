import { createHash } from 'node:crypto';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../', import.meta.url));
const supplements = JSON.parse(readFileSync(join(root, 'licenses/bundled-supplements.json'), 'utf8'));
const modules = '/node_modules/';

// noVNC 的顶层声明只列出相对路径。按已核对的版本收齐原文，并保留会被压缩器移除的署名。
function noVncNotices(dir, version) {
  if (version !== '1.7.0') throw new Error('请复核新版 noVNC 的随附声明和源码位置');
  const files = ['AUTHORS', 'docs/LICENSE.MPL-2.0', 'docs/LICENSE.OFL-1.1',
    'docs/LICENSE.BSD-3-Clause', 'docs/LICENSE.BSD-2-Clause', 'vendor/pako/LICENSE'];
  const attribution = readFileSync(join(dir, 'core/crypto/des.js'), 'utf8').match(/^\/\*[\s\S]*?\*\//)?.[0];
  if (!attribution?.includes('Widget Workshop')) throw new Error('noVNC 第三方署名不完整');
  return [
    'Source: https://registry.npmjs.org/@novnc/novnc/-/novnc-' + version + '.tgz',
    ...files.map(file => file + '\n' + readFileSync(join(dir, file), 'utf8').trim()),
    'core/crypto/des.js\n' + attribution,
  ];
}

// 从 Rollup 模块定位真实包目录，兼容 pnpm 嵌套、作用域包与 Windows 路径。
function bundledPackages(bundle) {
  const directories = new Set();
  for (const item of Object.values(bundle)) {
    if (item.type !== 'chunk') continue;
    for (const id of Object.keys(item.modules)) {
      const file = id.replaceAll('\\', '/').split('?')[0];
      if (file.includes('\0')) continue;
      const start = file.lastIndexOf(modules);
      if (start < 0) continue;
      const pkg = file.slice(start + modules.length).match(/^(?:@[^/]+\/)?[^/]+/);
      if (pkg) directories.add(file.slice(0, start + modules.length) + pkg[0]);
    }
  }
  const entries = new Map();
  for (const dir of directories) {
    const manifest = join(dir, 'package.json');
    if (!existsSync(manifest)) continue;
    const { name, version, license, licenses } = JSON.parse(readFileSync(manifest, 'utf8'));
    const files = readdirSync(dir, { withFileTypes: true })
      .filter(file => file.isFile() && /^(?:licen[cs]e|copying|notice|copyright)(?:[._-][\w.-]+)?$/i.test(file.name))
      .map(file => file.name).sort();
    const text = files.map(file => readFileSync(join(dir, file), 'utf8').trim());
    if (name === '@novnc/novnc') text.push(...noVncNotices(dir, version));
    const key = name + '@' + version;
    // 老包可能只提供单项 licenses 数组。khroma 仅有已逐字复核的随包正文，更新时重新确认。
    const declared = license ?? (Array.isArray(licenses) && licenses.length === 1 ? licenses[0] : null);
    let label = typeof declared === 'string' ? declared : declared?.type;
    if (!label && key === 'khroma@2.1.0' && files.length === 1 && files[0] === 'license' &&
        createHash('sha256').update(readFileSync(join(dir, 'license'))).digest('hex') ===
        '66b333b0f66759a0b710459e03f7029abe17f4358114a128d2c972e642961b49') label = 'MIT';
    if (!label?.trim() || label === 'REVIEW') throw new Error('请先复核分发许可 ' + key);
    if (/\b(?:AGPL|SSPL|BUSL|Remotion)\b|Affero General Public/i.test(label) || /^(?:@remotion\/|remotion$)/.test(name)) {
      throw new Error('请先复核分发许可 ' + key);
    }
    if (!text.length && Object.hasOwn(supplements, key)) {
      const { source, text: licenseText } = supplements[key];
      text.push(source, licenseText);
    }
    if (!text.length) throw new Error('缺少随附许可，请核对并按实际版本补充 ' + key);
    entries.set(key, [key, label, ...text].join('\n'));
  }
  return [...entries.keys()].sort().map(key => entries.get(key)).join('\n\n' + '='.repeat(72) + '\n\n');
}

// 交给构建器输出，以便自定义 outDir、容器和桌面预打包使用同一套声明。
export function releaseNotices() {
  return {
    name: 'haoz-release-notices',
    apply: 'build',
    generateBundle(_options, bundle) {
      const emit = (fileName, source) => this.emitFile({ type: 'asset', fileName, source });
      emit('LICENSE.txt', readFileSync(join(root, 'LICENSE'), 'utf8'));
      emit('THIRD_PARTY_NOTICES.md', readFileSync(join(root, 'THIRD_PARTY_NOTICES.md'), 'utf8'));
      for (const name of readdirSync(join(root, 'licenses')).sort()) {
        emit('licenses/' + name, readFileSync(join(root, 'licenses', name), 'utf8'));
      }
      const packages = bundledPackages(bundle);
      if (!packages) throw new Error('构建未识别到外部模块，请检查许可清单生成逻辑。');
      emit('licenses/bundled-dependencies.txt', packages + '\n');
    },
  };
}
