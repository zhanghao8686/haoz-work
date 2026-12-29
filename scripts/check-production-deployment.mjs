import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { readFileSync, readdirSync } from 'node:fs';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const cwd = fileURLToPath(new URL('../', import.meta.url));
const project = `haoz-check-${randomBytes(8).toString('hex')}`;
const env = { PATH: process.env.PATH, HOME: process.env.HOME, DB_NAME: 'check_install', HAOZ_TLS_DIR: '/tmp/haoz-check-tls' };
for (const name of [
  'PG_SUPERUSER_PASSWORD', 'DB_PASSWORD', 'DB_MIGRATOR_PASSWORD', 'REDIS_PASSWORD',
  'ADMIN_INIT_PASSWORD', 'KNIFE4J_PASSWORD', 'OPENWORK_CRYPTO_MASTER_KEY_V1',
  'OPENWORK_CRYPTO_DIGEST_KEY_V1', 'OPENWORK_CRYPTO_TURN_KEY_V1',
]) env[name] = randomBytes(32).toString('base64');

// 不读取开发机 .env，不把渲染后的密码或容器输出写进测试报告。
function compose(...args) {
  try {
    return execFileSync('docker', ['compose', '--env-file', '/dev/null', '-p', project,
      '-f', 'deploy/docker-compose.prod.yml', ...args], { cwd, env, encoding: 'utf8', stdio: 'pipe' }).trim();
  } catch (error) {
    if (args[0] === 'up') {
      const summary = String(error.stderr).split('\n').filter(line => /unhealthy|exited|failed/i.test(line));
      const details = compose('logs', '--no-color', '--tail', '120', 'postgres', 'redis')
        .split('\n').filter(line => /初始化 \w+\/V|ERROR:|FATAL:|Permission denied|No such file/.test(line));
      for (const line of [...summary, ...details].slice(-6)) {
        if (!/pass|key|secret|token|redis:\/\//i.test(line) && !Object.values(env).some(v => line.includes(v))) {
          console.error(line.slice(0, 180));
        }
      }
    }
    throw new Error(`隔离编排 ${project} 执行 ${args[0]} 失败`);
  }
}

/** 读取仓库内的非敏感配置模板。 */
function read(path) {
  return readFileSync(new URL(`../${path}`, import.meta.url), 'utf8');
}

test('PG17 新卷和最小权限后端，只有 TLS 入口对外', () => {
  const { services } = JSON.parse(compose('config', '--format', 'json'));
  const { postgres, redis, backend, 'web-gateway': web } = services;
  assert.match(postgres.image, /^pgvector\/pgvector:.*pg17$/);
  assert.notEqual(postgres.volumes.find(v => v.target === '/var/lib/postgresql/data').source, 'haoz_pg_data');
  for (const service of [postgres, redis, backend]) assert.equal(service.ports?.length ?? 0, 0);
  assert.deepEqual(web.ports.map(port => port.target), [443]);
  assert.equal(web.depends_on.backend.condition, 'service_healthy');
  assert.equal(backend.depends_on.postgres.condition, 'service_healthy');
  assert.equal(backend.depends_on.redis.condition, 'service_healthy');
  for (const column of ['bound_org_id', 'den.den_managed_turn', 'attempt_state', 'replaces_document_id',
    'den.den_managed_resource', 'r.revision', 'r.access_scope']) {
    assert.ok(postgres.healthcheck.test.some(arg => arg.includes(column)), `就绪检查缺少 ${column}`);
  }
  assert.ok(backend.healthcheck?.test.some(arg => arg.includes('127.0.0.1:1024/login')));
  assert.ok(web.volumes.some(v => v.read_only && v.source === env.HAOZ_TLS_DIR));
  const config = backend.environment;
  assert.equal(config.DB_USERNAME, 'openwork_app');
  assert.equal(config.DB_HOST, 'postgres');
  assert.equal(config.DB_NAME, env.DB_NAME);
  assert.equal(config.REDIS_HOST, 'redis');
  for (const name of ['DB_PASSWORD', 'REDIS_PASSWORD', 'ADMIN_INIT_PASSWORD', 'OPENWORK_CRYPTO_MASTER_KEY_V1',
    'OPENWORK_CRYPTO_TURN_KEY_V1', 'OPENWORK_CRYPTO_DIGEST_KEY_V1']) assert.ok(config[name] === env[name], name);
  assert.ok(!Object.values(config).some(value => [env.PG_SUPERUSER_PASSWORD, env.DB_MIGRATOR_PASSWORD].includes(value)));
  assert.ok(backend.volumes.some(v => v.type === 'volume' && v.target === config.OPENWORK_KB_STORAGEDIR));
});

test('生产验证码默认关闭，只有后端能收到显式配置的 SMTP 参数', () => {
  const services = () => JSON.parse(compose('config', '--format', 'json')).services;
  const initial = services().backend.environment;
  assert.equal(initial.OPENWORK_AUTH_OTP_ENABLED, 'false');
  assert.ok(!initial.MAIL_PASSWORD);
  const override = { OPENWORK_AUTH_OTP_ENABLED: 'true', MAIL_HOST: 'smtp.example.invalid',
    MAIL_PORT: '465', MAIL_USERNAME: 'login@example.invalid', MAIL_PASSWORD: randomBytes(24).toString('hex') };
  Object.assign(env, override);
  try {
    const configured = services();
    for (const [name, value] of Object.entries(override)) assert.ok(configured.backend.environment[name] === value, name);
    for (const [name, service] of Object.entries(configured)) {
      if (name !== 'backend') assert.ok(!Object.values(service.environment ?? {}).includes(override.MAIL_PASSWORD));
    }
  } finally {
    for (const key of Object.keys(override)) delete env[key];
  }
});

test('后台生产资源和管理 API 同源，不注入整个构建环境', () => {
  assert.match(read('admin-web/.env.production'), /^VITE_APP_API_URL=['"]?\/api['"]?$/m);
  const vite = read('admin-web/vite.config.ts');
  assert.match(vite, /['"]\/admin\/['"]/);
  assert.doesNotMatch(vite, /['"]process\.env['"]:\s*process\.env/);
});

test('管理接口不落入静态回退，问答独立关闭缓冲、缓存和压缩', () => {
  const nginx = read('deploy/nginx/haoz-work.conf');
  assert.match(nginx, /listen 443 ssl/);
  assert.match(nginx, /proxy_hide_header Access-Control-Allow-Origin;/);
  assert.doesNotMatch(nginx, /add_header Access-Control-Allow-Origin/i);
  assert.match(nginx, /error_page 413 = @admin_upload_limit;/);
  assert.match(nginx, /location (?:\^~ )?\/admin\/openwork\/\s*{[^}]*proxy_pass/);
  assert.match(nginx, /location \/api\/\s*{[^}]*proxy_pass http:\/\/haoz_work_backend\/;/);
  const ask = nginx.match(/location = \/v1\/kb\/ask\s*{([^}]+)}/)?.[1] ?? '';
  for (const directive of ['proxy_buffering', 'proxy_cache', 'gzip']) assert.ok(ask.includes(`${directive} off;`), directive);
  assert.doesNotMatch(nginx, /\$(?:request|request_uri|args|http_authorization)\b/);
  const prod = read('backend/sa-base/src/main/resources/prod/sa-base.yaml');
  assert.match(prod, /currentSchema=smart_admin,den,gateway,knowledge,public/);
  assert.doesNotMatch(prod, /pattern:.*%(?:r|q|U)/);
});

test('只允许设备中继端点升级为 WebSocket，派发流不经代理缓冲', () => {
  const nginx = read('deploy/nginx/haoz-work.conf');
  const upgrade = nginx.match(/map "\$uri:\$http_upgrade" \$relay_upgrade\s*{([^}]+)}/)?.[1] ?? '';
  assert.deepEqual(upgrade.trim().split(/\s+/), ['default', '"";', '"/v1/relay/ws:websocket"', 'websocket;']);
  assert.match(nginx, /map \$relay_upgrade \$relay_connection\s*{\s*default "";\s*websocket upgrade;\s*}/);
  assert.match(nginx, /proxy_http_version 1\.1;/);
  assert.match(nginx, /proxy_set_header Upgrade \$relay_upgrade;/);
  assert.match(nginx, /proxy_set_header Connection \$relay_connection;/);
  assert.match(nginx, /location \/v1\/relay\/devices\/\s*{[^}]*proxy_buffering off;/);
});

test('企业版不继承上游自动发布配置', () => {
  for (const variant of ['enterprise', 'haoz']) {
    assert.match(read(`client/apps/desktop/electron-builder.${variant}.yml`), /^publish: null$/m);
  }
});

test('首装清单完整覆盖四域的版本文件，顺序不倒置', () => {
  const expected = ['smart_admin', 'den', 'gateway', 'knowledge'].flatMap(schema =>
    readdirSync(`${cwd}sql/postgresql/${schema}`).filter(name => /^V\d+__.*\.sql$/.test(name))
      .sort((a, b) => a.localeCompare(b, 'en', { numeric: true })).map(name => `${schema}/${name}`));
  const entries = read('deploy/bootstrap-postgres.sql').matchAll(/^\\i \/bootstrap\/migrations\/(.+)$/gm);
  assert.deepEqual(Array.from(entries, match => match[1]), expected);
});

test('隔离空卷首装四域、扩展、权限及重建后数据', { skip: !process.argv.includes('--integration') }, () => {
  const sql = statement => compose('exec', '-T', 'postgres', 'psql', '-XAtq', '-U', 'postgres',
    '-d', env.DB_NAME, '-v', 'ON_ERROR_STOP=1', '-c', statement);
  try {
    compose('up', '-d', '--wait', '--wait-timeout', '90', 'postgres', 'redis');
    assert.equal(sql("select count(*) from pg_extension where extname in ('pg_trgm','vector')"), '2');
    assert.equal(sql(`select count(*) from pg_namespace where nspname in ('smart_admin','den','gateway','knowledge')
      and has_schema_privilege('openwork_app',oid,'usage') and not has_schema_privilege('openwork_app',oid,'create')
      and nspowner='openwork_migrator'::regrole`), '4');
    assert.equal(sql(`select count(*) from pg_roles where rolname in ('openwork_app','openwork_migrator')
      and not (rolsuper or rolcreaterole or rolcreatedb or rolbypassrls or has_schema_privilege(oid,'public','CREATE')
        or has_database_privilege(oid,current_database(),'CREATE'))`), '2');
    for (const table of ['smart_admin.t_menu', 'den.den_managed_turn', 'gateway.gw_usage_log', 'knowledge.kb_document']) {
      assert.equal(sql(`select has_table_privilege('openwork_app','${table}','INSERT')
        and not has_table_privilege('openwork_app','${table}','TRUNCATE')`), 't');
    }
    sql('create table public.install_probe as select 1 as marker');
    compose('up', '-d', '--force-recreate', '--wait', '--wait-timeout', '90', 'postgres', 'redis');
    assert.equal(sql('select marker from public.install_probe'), '1');
    // 仅在本轮临时卷模拟旧表已存在、最新迁移还没完成的情况，执行容器实际使用的探针。
    const probe = execFileSync('docker', ['inspect', '--format', '{{index .Config.Healthcheck.Test 1}}',
      compose('ps', '-q', 'postgres')], { cwd, env, encoding: 'utf8' }).trim();
    const checkReady = () => compose('exec', '-T', 'postgres', 'sh', '-c', probe);
    checkReady();
    assert.equal(sql(`select count(*) from pg_attribute where attrelid='den.den_managed_resource'::regclass
      and col_description(attrelid,attnum) is not null and
        ((attname='access_scope' and not attnotnull and atttypid='jsonb'::regtype)
        or (attname='revision' and attnotnull and atttypid='bigint'::regtype))`), '2');
    sql('alter table den.den_managed_resource rename column access_scope to pending_access');
    assert.throws(checkReady, /执行 exec 失败/);
    sql('alter table den.den_managed_resource rename column pending_access to access_scope');
    checkReady();
    sql('alter table knowledge.kb_document rename column replaces_document_id to pending_migration');
    assert.throws(checkReady, /执行 exec 失败/);
    sql('alter table knowledge.kb_document rename column pending_migration to replaces_document_id');
    checkReady();
  } finally {
    compose('down', '--volumes');
  }
});
