import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import test from "node:test";
import { fileURLToPath, pathToFileURL } from "node:url";
import { isBuildAffected } from "./build-inputs.mjs";
import { apiDeploymentCommit } from "./runtime-scope.mjs";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const read = (path) => readFileSync(join(ROOT, path), "utf8");
const workflow = (name) => read(`.github/workflows/${name}.yml`);

// These checks deliberately inspect the small workflow boundary, without
// installing a YAML parser or starting the builds/services they guard.
function job(source, id) {
  const lines = source.split("\n");
  const start = lines.indexOf(`  ${id}:`);
  assert.notEqual(start, -1, `Missing job ${id}`);
  const next = lines.findIndex((line, index) => index > start && /^  \S/.test(line));
  return lines.slice(start, next === -1 ? undefined : next).join("\n");
}

test("Daytona builds and previews the mounted client with the caller's Node options", () => {
  const start = read(".devcontainer/start-daytona-server.sh");
  assert.ok(start.includes("pnpm build:web") && start.includes("pnpm --filter @openwork/app exec vite preview"));
  assert.doesNotMatch(start, /NODE_OPTIONS=|git clone/);
});

const scopedBuilds = [
  ["ci-sdk", "sdk", "generated-sdk"],
  ["api-contract", "den-contract", "openapi-snapshot-and-lint"],
  ["dev-daytona-snapshot", "runtime", "publish-daytona-snapshot"],
  ["refresh-api-docs", "api-docs", "refresh"],
];

for (const [name, target, build] of scopedBuilds) {
  test(`${name}: a cheap independent selector gates the expensive job and fails open`, () => {
    const source = workflow(name);
    const scope = job(source, "scope");
    assert.doesNotMatch(scope, /\b(?:pnpm|docker)\b|^    (?:services|needs|environment):/m);
    assert.match(scope, /fetch-depth: 2/);
    assert.match(scope, /node-version: 24\.22\.1/);
    assert.match(scope, /continue-on-error: true/);
    assert.ok(scope.includes(`node .github/scripts/build-inputs.mjs --target ${target} --base "$BASE_SHA" --head "$HEAD_SHA"`));
    assert.match(scope, /BASE_SHA: \$\{\{ github\.event\.before \}\}/);
    assert.match(scope, /HEAD_SHA: \$\{\{ github\.sha \}\}/);
    assert.match(scope, /steps\.inputs\.outcome == 'success' && steps\.inputs\.outputs\.fingerprint != ''/);
    assert.match(scope, /steps\.inputs\.outputs\.affected \|\| 'true'/);
    const consumer = job(source, build);
    assert.match(consumer, /^    needs: scope$/m);
    assert.match(consumer, /if: \$\{\{ !cancelled\(\).*needs\.scope\.outputs\.affected != 'false'/);
    // A static GitHub path list can miss a newly declared workspace dependency
    // before the selector ever gets a chance to inspect it.
    assert.doesNotMatch(source.split("permissions:")[0], /^    paths:/m);
  });
}

test("SDK typecheck, build and managed contracts use the client workspace", () => {
  const sdk = job(workflow("ci-sdk"), "generated-sdk");
  const contract = job(workflow("api-contract"), "openapi-snapshot-and-lint");
  for (const source of [sdk, contract]) assert.ok(source.includes("uses: ./.github/actions/setup-tests"));
  assert.match(sdk, /run: pnpm sdk:check/);
  assert.match(sdk, /run: pnpm sdk:build/);
  assert.ok(contract.includes("run: node scripts/check-mit-compliance.mjs"));
  assert.ok(contract.includes("run: node scripts/check-api-contract.mjs"));
});

test("runtime pushes cannot evict another selected push, while scheduled/manual HEAD promotion stays intact", () => {
  const source = workflow("dev-daytona-snapshot");
  assert.match(source, /group: \$\{\{ github\.workflow \}\}-\$\{\{ github\.event_name == 'push' && github\.sha \|\| 'promotion' \}\}/);
  assert.match(source, /cancel-in-progress: false/);
  assert.doesNotMatch(source, /cancel-in-progress: true/);
  assert.match(source, /cron: "0 3 \* \* \*"/);
  assert.match(source, /workflow_dispatch:/);
  const scope = job(source, "scope");
  assert.equal((scope.match(/if: github\.event_name == 'push'/g) ?? []).length, 3);
  const publish = job(source, "publish-daytona-snapshot");
  assert.match(publish, /github\.event_name != 'push' \|\| needs\.scope\.outputs\.affected != 'false'/);
  assert.match(publish, /concurrency:\n      group: \$\{\{ github\.workflow \}\}-snapshot-\$\{\{ github\.sha \}\}\n      cancel-in-progress: false/);
  assert.match(publish, /ref: \$\{\{ github\.sha \}\}/);
  assert.match(publish, /git rev-parse --short=7 HEAD/);
  assert.match(publish, /snapshot_name="\$\{DAYTONA_SNAPSHOT_NAME_BASE:-openwork\}-dev-\$\{short_sha\}"/);
  assert.match(publish, /steps\.existing\.outputs\.exists != 'true' \|\| inputs\.force == true/);
  assert.match(publish, /\.\/scripts\/create-daytona-openwork-snapshot\.sh "\$\{DAYTONA_SNAPSHOT_NAME\}"/);
  for (const name of ["Promote snapshot to web production pin", "Redeploy Den API to apply production pin"]) {
    const step = publish.slice(publish.indexOf(`- name: ${name}`)).split(/\n      - name:/)[0];
    assert.match(step, /if: .*github\.event_name != 'push'/, name);
  }
  assert.match(publish, /steps\.pin\.outputs\.changed == 'true'/);
  assert.match(publish, /--keep "\$DAYTONA_SNAPSHOT_NAME"/);
  assert.match(publish, /--keep "\$current_pin"/);
  assert.match(publish, /--keep-count 5/);
  assert.match(publish, /--channel release/);
  assert.match(publish, /--keep-count 20/);
  assert.match(publish, /prune skipped: current pin unknown/);
});

test("i18n remains a standalone, dependency-free source audit with a fail-open selector", () => {
  const source = workflow("ci-i18n");
  assert.doesNotMatch(source, /^    (?:needs|services):|\bpnpm\b|\bdocker\b/m);
  assert.match(source, /--target i18n --base "\$BASE_SHA" --head "\$HEAD_SHA"/);
  assert.match(source, /steps\.inputs\.outcome != 'success' \|\| steps\.inputs\.outputs\.fingerprint == '' \|\| steps\.inputs\.outputs\.affected != 'false'/);
  assert.match(source, /run: node scripts\/i18n-audit\.mjs --ci/);
  for (const path of ["apps/app/src/i18n/locales/en.ts", "apps/app/src/react-app/app.tsx", "scripts/i18n-audit.mjs", ".github/workflows/ci-i18n.yml", "package.json", ".nvmrc"]) {
    assert.equal(isBuildAffected("i18n", [path]), true, path);
  }
  for (const path of ["packages/docs/images/screenshot.png", "apps/app/tests/example.test.ts", "apps/server/src/server.ts", "ee/apps/landing/app/page.tsx"]) {
    assert.equal(isBuildAffected("i18n", [path]), false, path);
  }
});

test("runtime/SDK/contract/API-docs inputs exclude unrelated landing, docs and screenshots", () => {
  for (const target of ["runtime", "sdk", "den-contract", "api-docs"]) {
    for (const path of ["ee/apps/landing/app/page.tsx", "packages/docs/images/example.png", "docs/example.md", "reports/example-screenshot.png"]) {
      assert.equal(isBuildAffected(target, [path]), false, `${target}: ${path}`);
    }
    assert.equal(isBuildAffected(target, null), true, `${target}: unknown diff`);
  }
  for (const [target, paths] of [
    ["runtime", ["apps/app/src/react-app/app.tsx", "apps/server/src/server.ts", "packages/types/src/index.ts", "packages/opencode-plugin/src/plugin.ts", "packages/remote-sessions/src/index.ts", ".devcontainer/Dockerfile.daytona-server", "scripts/create-daytona-openwork-snapshot.sh", ".github/workflows/dev-daytona-snapshot.yml"]],
    ["sdk", ["apps/app/tests/managed-resource-picker.test.tsx", "packages/sdk/script/generate.mjs", "scripts/check-api-contract.mjs", ".github/workflows/ci-sdk.yml"]],
    ["den-contract", ["apps/app/tests/managed-resource-picker.test.tsx", ".spectral.yaml", "scripts/api-lint.mjs", ".github/workflows/api-contract.yml"]],
    ["api-docs", ["apps/app/tests/managed-resource-picker.test.tsx", "scripts/check-api-contract.mjs", ".github/scripts/runtime-scope.mjs", ".github/workflows/refresh-api-docs.yml"]],
  ]) for (const path of paths) assert.equal(isBuildAffected(target, [path]), true, `${target}: ${path}`);
});

function workspaceClosure(names) {
  const packages = new Map();
  for (const parent of ["apps", "packages"]) {
    for (const entry of readdirSync(join(ROOT, parent), { withFileTypes: true })) {
      const path = `${parent}/${entry.name}`;
      if (!entry.isDirectory() || !existsSync(join(ROOT, path, "package.json"))) continue;
      const body = JSON.parse(read(`${path}/package.json`));
      packages.set(body.name, { path, body });
    }
  }
  const selected = new Set();
  const pending = [...names];
  while (pending.length) {
    const name = pending.pop();
    if (selected.has(name)) continue;
    const entry = packages.get(name);
    assert.ok(entry, `Missing workspace ${name}`);
    selected.add(name);
    for (const field of ["dependencies", "devDependencies", "optionalDependencies", "peerDependencies"]) {
      for (const [dependency, version] of Object.entries(entry.body[field] ?? {})) {
        if (packages.has(dependency) || version.startsWith("workspace:")) pending.push(dependency);
      }
    }
  }
  return [...selected].map((name) => packages.get(name).path);
}

test("runtime changes include the app/server closure and the actual development launcher", () => {
  for (const source of workspaceClosure(["@openwork/app", "openwork-server", "opencode-openwork"])) {
    assert.equal(isBuildAffected("runtime", [source + "/package.json"]), true, source);
  }
  for (const source of [".devcontainer/Dockerfile.daytona-server", ".devcontainer/start-daytona-server.sh"]) {
    assert.ok(read(source).length);
    assert.equal(isBuildAffected("runtime", [source]), true, source);
  }
});

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), "runtime-scope-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const git = (...args) => execFileSync("git", args, { cwd: root, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim();
  const write = (path, text) => {
    mkdirSync(dirname(join(root, path)), { recursive: true });
    writeFileSync(join(root, path), text);
  };
  const commit = (message) => {
    git("add", ".");
    git("-c", "user.name=CI fixture", "-c", "user.email=ci@example.invalid", "-c", "commit.gpgsign=false", "commit", "-m", message);
    return git("rev-parse", "HEAD");
  };
  git("init", "--initial-branch=dev");
  write("package.json", '{"private":true}');
  write("ee/apps/den-api/package.json", '{"name":"@fixture/den-api"}');
  write("ee/apps/den-api/src/app.ts", "export const version = 1;\n");
  const initial = commit("initial fixture");
  return { root, git, write, commit, initial };
}

test("API docs wait for an actual API deployment input, not a filtered workflow/docs commit", (t) => {
  const f = fixture(t);
  f.write("packages/docs/example.mdx", "docs only");
  f.commit("docs change");
  f.write(".github/workflows/refresh-api-docs.yml", "name: refreshed workflow\n");
  f.write(".github/scripts/runtime-scope.mjs", "// helper only\n");
  const filtered = f.commit("docs refresh workflow change");
  assert.notEqual(filtered, f.initial);
  assert.equal(apiDeploymentCommit({ root: f.root }), f.initial);
  f.write("ee/apps/den-api/src/app.ts", "export const version = 2;\n");
  const api = f.commit("API change");
  f.write("ee/apps/landing/app/page.tsx", "landing only");
  f.commit("landing change");
  assert.equal(apiDeploymentCommit({ root: f.root }), api);
  f.write("ee/apps/den-api/src/app.ts", "export const version = 1;\n");
  const revert = f.commit("revert API change");
  assert.equal(apiDeploymentCommit({ root: f.root }), revert);
  assert.throws(() => apiDeploymentCommit({ root: f.root, ref: "missing-ref" }));
});

test("API docs reject a shallow false baseline and can read filtered deployment history", (t) => {
  const f = fixture(t);
  f.write("packages/docs/example.mdx", "docs only");
  const head = f.commit("docs change");
  f.git("config", "uploadpack.allowFilter", "true");
  const clone = join(f.root, "shallow");
  f.git("clone", "--depth=1", pathToFileURL(f.root).href, clone);
  assert.throws(() => apiDeploymentCommit({ root: clone }), /Complete API deployment history is unavailable/);
  execFileSync("git", ["fetch", "--no-tags", "--filter=blob:none", "--unshallow", "origin", head], {
    cwd: clone, stdio: ["ignore", "pipe", "pipe"],
  });
  assert.equal(apiDeploymentCommit({ root: clone }), f.initial);
  assert.equal(f.git("rev-parse", "--is-shallow-repository"), "false", "The source clone's history is untouched");
});

test("API docs use dynamic transitive workspace deployment inputs", (t) => {
  const f = fixture(t);
  f.write("packages/shared/package.json", '{"name":"@fixture/shared"}');
  f.write("packages/shared/src/index.ts", "export const shared = 1;\n");
  f.write("ee/apps/den-api/package.json", '{"name":"@fixture/den-api","dependencies":{"@fixture/shared":"workspace:*"}}');
  f.commit("declare shared input");
  f.write("packages/shared/src/index.ts", "export const shared = 2;\n");
  const shared = f.commit("shared API input change");
  f.write("packages/docs/example.mdx", "docs only");
  f.commit("docs change");
  assert.equal(apiDeploymentCommit({ root: f.root }), shared);
});

test("API docs resolve a dev merge commit, not the undeployed topic branch commit", (t) => {
  const f = fixture(t);
  f.git("checkout", "-b", "topic");
  f.write("ee/apps/den-api/src/app.ts", "export const version = 2;\n");
  f.commit("topic API change");
  f.git("checkout", "dev");
  f.write("packages/docs/example.mdx", "docs only");
  f.commit("dev docs change");
  f.git("-c", "user.name=CI fixture", "-c", "user.email=ci@example.invalid", "-c", "commit.gpgsign=false", "merge", "--no-ff", "topic", "-m", "merge fixture");
  assert.equal(apiDeploymentCommit({ root: f.root }), f.git("rev-parse", "HEAD"));
});

test("out-of-order selectors cannot cancel a newer refresh, which waits for the fail-open deployment target", () => {
  const source = workflow("refresh-api-docs");
  assert.doesNotMatch(source.split("jobs:")[0], /^concurrency:/m);
  assert.match(job(source, "refresh"), /concurrency:\n      group: \$\{\{ github\.workflow \}\}-\$\{\{ github\.sha \}\}\n      cancel-in-progress: false/);
  assert.match(job(source, "scope"), /run: node \.github\/scripts\/runtime-scope\.mjs "\$HEAD_SHA"/);
  assert.match(job(source, "scope"), /if: steps\.inputs\.outcome != 'success' \|\| steps\.inputs\.outputs\.fingerprint == '' \|\| steps\.inputs\.outputs\.affected != 'false'/);
  assert.match(job(source, "scope"), /git fetch --no-tags --filter=blob:none --unshallow origin "\$HEAD_SHA"/);
  assert.match(job(source, "scope"), /if: steps\.history\.outcome == 'success'/);
  assert.match(job(source, "refresh"), /DEPLOYMENT_SHA: \$\{\{ needs\.scope\.outputs\.deployment_sha \|\| github\.sha \}\}/);
  assert.ok(source.includes('compare/$DEPLOYMENT_SHA...${version#commit }'));
  assert.match(source, /matches.*-ge 3/);
  assert.match(source, /SECONDS \+ 30 \* 60/);
  assert.match(source, /MINTLIFY_API_KEY: \$\{\{ secrets\.MINTLIFY_API_KEY \}\}/);
  assert.match(source, /https:\/\/api\.mintlify\.com\/v1\/project\/update\//);
});
