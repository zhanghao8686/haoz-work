# Haoz Work

[简体中文](./README.md) · **English** · [MIT](./LICENSE) · [Architecture](#architecture) · [Contributing](./CONTRIBUTING.md) · [Security](./SECURITY.md)

**A self-hosted AI workspace for teams.** Employees can look up policies, fill in templates and check documents in one conversation. Administrators control access to sources and models and can trace the cost of individual requests.

[Expense example](#expense-example) · [Admin workflow](#admin-workflow) · [More screenshots](#more-screenshots) · [Quick start](#quick-start) · [Production deployment](#production-deployment) · [Verification](#verification)

> “I’m traveling to City A in December 2026. What’s the nightly hotel limit?”
>
> The employee selects the hotel policy. The answer cites Article 4 and gives a limit of **CNY 400 per night**. The usage record identifies the run, model, organization instructions and knowledge base revision.

![An employee checks the nightly hotel cap for City A, with a source passage and a usage record](./docs/images/client-knowledge-chat.png)

All 24 screenshots (10 employee views and 14 admin views) show the product running in an isolated environment. The web client connects to a local workspace and shares the Java backend with the admin console. The organizations, people, policies and billing data are fictional. A local simulator supplies model responses. The screenshots use the Chinese interface, which retains the OpenWork name in some places.

## Expense example

An employee paid CNY 460 for one night and has only the hotel invoice. Here’s how to check the amount and paperwork against the travel policy.

### 1. Choose the policy and review steps

Select the travel policy collection under **Knowledge scope** or bring one document into the chat from the knowledge browser. Open **Skills** to inspect the version and steps of the travel document review skill. This skill describes a review procedure. It cannot run scripts, send email or submit an expense claim.

![The travel document review skill shows its version, steps and example](./docs/images/client-skills.png)

### 2. Fill in the template and preview the question

Choose the travel expense template. Enter City A, December 12, 2026, one night and CNY 460. Select **Hotel invoice only**, then validate and preview the question. Apply the template and add any context before sending.

![Travel expense template with a date, city, nights, amount, receipts and a preview](./docs/images/client-prompt-template.png)

### 3. Check the amount and the paperwork

The review flags **CNY 60 over the limit** and a **missing itinerary**. Each finding links to the relevant clause. The organization’s expense approval process still determines what gets reimbursed.

![The review flags a missing itinerary and a CNY 60 overage, each linked to its source](./docs/images/client-expense-review.png)

### 4. Verify the source

Open citation 1 next to the missing itinerary. The side panel identifies the document version and highlights Article 5. Switch to citation 2 to check the amount, city and effective dates in Article 4.

![Citation 1 opens the hotel policy and highlights the invoice and itinerary requirement](./docs/images/client-knowledge-source.png)

## Admin workflow

### Prepare the documents and check access

Import the policy into a knowledge base, inspect the processing status, versions and chunks, then test retrieval with a typical employee question. Check the effective access of individual members separately. An administrator’s search results reflect that administrator’s permissions.

![Knowledge bases grouped by topic, with document counts, chunks and visibility](./docs/images/admin-knowledge.png)

### Publish instructions, templates and skills

Use the managed resource center to maintain response guidelines, form templates and script-free skills. Grant access across the organization, by role or to named members. If a member signs in on two devices, expand the acknowledgements to check the version and activity on each client. Acknowledgements show what clients have applied. The service checks authorization again at use time.

![Per-member access to the travel expense template and version acknowledgements from two signed-in clients](./docs/images/admin-resource-receipts.png)

### Reconcile usage by run ID

Review token usage by organization, date and model. To investigate a charge, use the employee’s run ID to find the corresponding calls. Check the purpose, model, reserved amount and metering status. Keep pending reservations separate from settled costs.

![Daily token usage and per-model trends in the admin console](./docs/images/admin-usage.png)

## Features and availability

| Feature | What it covers |
| --- | --- |
| Accounts and desktop policies | Organizations, members, invitations, roles, passwords, OIDC sign-in and desktop callbacks. Optional SMTP codes are off by default in production. Administrators can set sandbox requirements, personal key restrictions and branding. |
| Knowledge and managed resources | Employees choose authorized collections or files and open cited passages. The server checks resource revisions, purposes and model routes. Access controls apply to questions, history and source views. |
| Personal library and plugins | `/v1/me/library` returns items scoped to the organization and user. In legacy mode it also includes authorized plugins and MCP connections. Administrators can publish, archive, restore and grant access to plugins. |
| Tool approvals | Requesters see pending actions in the conversation. Authorized reviewers can allow one use or deny the request. The admin console retains the decision history. |
| Model gateway and quotas | OpenAI Chat Completions, Responses, Anthropic and Gemini, with streaming, model access controls, failover, key rotation, rate limits and quota requests. Employees can use organization models without their own upstream keys. |
| Devices and audit | Heartbeats, connectivity probes, forced sign-out and audit records. Remote access respects both the organization ceiling and local settings. Options are off, new tasks only or all sessions. |

**The examples use two organization configurations.** The travel workflow runs in a managed organization. Library plugins and tool approvals are shown in a separate organization using legacy mode. The managed pilot excludes these legacy plugin and approval routes. Members also need the relevant permissions and a current client sync.

- **Managed mode** requires `managedWork.knowledgeChat` in the organization’s `feature_flags_json`. Enable `managedWork.templates` and `managedWork.skills` separately. Also configure [inference and retention](#inference-and-retention).
- **Legacy mode** applies when `managedWork` is absent. The top-level `toolPermissions` flag controls approvals and defaults to enabled in this mode. An explicit `managedWork` setting with knowledge chat disabled does not revert to legacy mode.

For an approved pilot, merge the following fragment into the organization’s `feature_flags_json`, preserving other settings. Use JSON booleans. Enabling these flags alone does not grant members access to documents.

```json
{
  "managedWork": {
    "knowledgeChat": true,
    "templates": true,
    "skills": true
  }
}
```

## More screenshots

Expand a group to browse the other 16 screenshots. Select an image to view it at full size.

<details>
<summary><strong>Employee workspace, knowledge browser and personal usage</strong> · 3 screenshots</summary>

**Start a task and choose a knowledge scope, template or skill**

![Start a task and choose a knowledge scope, template or skill](./docs/images/client-home.png)

**Three travel documents with options to use one file or the entire collection**

![Three travel documents with options to use one file or the entire collection](./docs/images/client-knowledge.png)

**Personal usage, cost trends and the quota request action**

![Personal usage, cost trends and the quota request action](./docs/images/client-usage.png)

</details>

<details>
<summary><strong>Document chunks, retrieval tests, member access and managed resources</strong> · 4 screenshots</summary>

**Document version, processing status and source chunks for the hotel policy**

![Document version, processing status and source chunks for the hotel policy](./docs/images/admin-knowledge-chunks.png)

**A retrieval test for hotel expenses and receipts shows the matching passages**

![A retrieval test for hotel expenses and receipts shows the matching passages](./docs/images/admin-knowledge-search.png)

**Effective access, grant origin and sync status for each member**

![Effective access, grant origin and sync status for each member](./docs/images/admin-knowledge-access.png)

**The managed resource list shows instructions, templates and script-free skills**

![The managed resource list shows instructions, templates and script-free skills](./docs/images/admin-resources.png)

</details>

<details>
<summary><strong>Personal library, organization plugins and tool approvals</strong> · 4 screenshots</summary>

**An employee opens the shared customer interview plugin and inspects its summary skill**

![An employee opens the shared customer interview plugin and inspects its summary skill](./docs/images/client-library.png)

**Published organization plugins and access controls**

![Published organization plugins and access controls](./docs/images/admin-plugins.png)

**The employee sees two pending requests to export interview notes and send a delivery email**

![The employee sees two pending requests to export interview notes and send a delivery email](./docs/images/client-tool-approval.png)

**The review queue lists reasons, pending requests and previous decisions**

![The review queue lists reasons, pending requests and previous decisions](./docs/images/admin-tool-approvals.png)

</details>

<details>
<summary><strong>Admin sign-in, gateway, cost review and devices</strong> · 5 screenshots</summary>

**Admin sign-in with account, password and verification code**

![Admin sign-in with account, password and verification code](./docs/images/admin-login.png)

**Gateway overview with token totals, providers, models, members and pending work**

![Gateway overview with token totals, providers, models, members and pending work](./docs/images/admin-dashboard.png)

**Upstream providers, protocols, credential status and model catalogs**

![Upstream providers, protocols, credential status and model catalogs](./docs/images/admin-gateway.png)

**Call detail with run ID, purpose, pending verification and reserved cost**

![Call detail with run ID, purpose, pending verification and reserved cost](./docs/images/admin-cost-review.png)

**Device inventory with online status, platform and organization remote access limit**

![Device inventory with online status, platform and organization remote access limit](./docs/images/admin-devices.png)

</details>

## Architecture

```mermaid
flowchart LR
    C["Employee workspace · Electron / Web"] -->|"/v1 · Sign-in, knowledge and approvals"| S["sa-admin · Spring Boot"]
    A["Admin console · Vue"] -->|"/admin/openwork"| S
    S --> D["openwork-den"]
    S --> G["openwork-gateway"]
    D -->|"Approved inference"| G
    C <-->|"/v1/relay/ws"| D
    D --> P[("PostgreSQL 17")]
    D --> R[("Redis")]
    G --> P
    G --> R
    G --> M["Approved model providers"]
```

| Directory | Responsibility and stack |
| --- | --- |
| [client](./client/) | React, TypeScript, Electron, the web interface and the local `openwork-server`. |
| [admin-web](./admin-web/) | Vue 3, Ant Design Vue and ECharts for organizations, knowledge, models, usage, devices and audit records. |
| [backend/sa-admin](./backend/sa-admin/) | Spring Boot 3.5 entry point and admin APIs. [sa-base](./backend/sa-base/) and [openwork-common](./backend/openwork-common/) provide shared services. |
| [backend/openwork-den](./backend/openwork-den/) | Identity, desktop policies, knowledge and resource permissions, plugins, tool approvals, devices and the reverse WebSocket relay. |
| [backend/openwork-gateway](./backend/openwork-gateway/) | Model proxy under `/api/v1`, authorization, routing, quotas and metering. |
| [sql/postgresql](./sql/postgresql/) · [deploy](./deploy/) | Versioned scripts for four schemas, database bootstrap, Docker Compose and HTTPS ingress. |

## Quick start

Use a **fresh local development instance**. Prepare JDK 17 or 21, Maven 3.9+, Docker Compose v2, Node.js `>=24.22.1 <25`, pnpm 11.4.0 for the employee client, pnpm 10.33.2 for the admin UI, and Bun. Desktop builds and client contract tests use Bun. The local Compose stack provides PostgreSQL 17, pgvector, pg_trgm and Redis 7.

### 1. Prepare the environment

```bash
git clone https://github.com/zhanghao8686/haoz-work.git
cd haoz-work
cp -n .env.example .env
chmod 600 .env
```

Edit your local `.env` copy of the [environment template](./.env.example). Keep credentials out of Git. Run the remaining commands from the root of `haoz-work`.

- Keep the default database roles `openwork_migrator` and `openwork_app`. Set independent values for `PG_SUPERUSER_PASSWORD`, `DB_MIGRATOR_PASSWORD` and `DB_PASSWORD`. Choose free ports for `DB_PORT` and `REDIS_PORT`. Local Redis binds to loopback only. Leave `REDIS_PASSWORD` empty for this local setup.
- Create a private directory with mode `0700`. Set `OPENWORK_KB_STORAGEDIR` to its absolute path. Run the generator below once for each of the three key variables and store the keys separately.
- For the first boot, set `ADMIN_INIT_USERNAME`, `ADMIN_INIT_PASSWORD` and the four `OPENWORK_BOOTSTRAP_*` values to provision the console administrator and organization owner. Remove bootstrap passwords after verifying both accounts. Set `KNIFE4J_PASSWORD` if needed.

`OPENWORK_CRYPTO_MASTER_KEY_V1` · `OPENWORK_CRYPTO_TURN_KEY_V1` · `OPENWORK_CRYPTO_DIGEST_KEY_V1`

```bash
openssl rand -base64 32
```

### 2. Initialize the database and start the backend

Run the initialization once on an empty local database. The Bash commands below source `.env`. Only source a reviewed, shell-compatible file and quote values containing spaces. Check that initialization reports success for all four schemas and the runtime account before continuing.

```bash
docker compose -p haoz-dev --env-file .env -f deploy/docker-compose.yml up -d --wait
set -a
source ./.env
set +a
PG_CONTAINER=haoz-work-postgres scripts/init-local-db.sh
unset PG_SUPERUSER_PASSWORD DB_MIGRATOR_PASSWORD
```

Start the backend in the same terminal. On subsequent starts, reload the runtime configuration and start the service without repeating the database initialization.

```bash
mvn -f backend/pom.xml -DskipTests package
java -jar backend/sa-admin/target/sa-admin-dev-1.0.0-SNAPSHOT.jar
```

The backend defaults to `http://127.0.0.1:1024`. Development API documentation is available at `/doc.html`.

### 3. Start the admin console

In a new terminal, run the following commands. Open `http://localhost:8081` and sign in as the console administrator. Select an organization, connect an upstream provider, publish a model and give a test member access.

```bash
pnpm --dir admin-web install --frozen-lockfile --strict-peer-dependencies
pnpm --dir admin-web run dev
```

### 4. Start the employee client

Install the client dependencies and launch Electron in another terminal. The desktop development script starts Vite when needed. Sign in as the organization owner or an invited employee and select a workspace.

```bash
pnpm --dir client install --frozen-lockfile
OPENWORK_DEN_BASE_URL=http://127.0.0.1:1024 pnpm --dir client/apps/desktop run dev
```

For a web preview, run the following command separately after installing client dependencies. The default port is `5173`. Connect to a workspace server to create a full session. If the development build has no `openwork://` handler, copy the one-time sign-in code from the authentication page and paste it into the client. Keep that code private.

```bash
pnpm --dir client/apps/app run dev:web
```

## Production deployment

### Install in a new environment

The [production Compose file](./deploy/docker-compose.prod.yml) targets a clean, independent installation. Use a separate environment file, project name and data volumes. Map older `OPENWORK_DB_*`, `OPENWORK_REDIS_*`, `OPENWORK_PG_*` and `OPENWORK_ADMIN_INIT_*` variables using the [current template](./.env.example). Set a Redis password. Point `HAOZ_TLS_DIR` to a directory containing `fullchain.pem` and `privkey.pem`, and `HAOZ_POLICY_DIR` to a controlled, read-only policy directory.

Prepare the production `.env` in a separate deployment checkout. Test initialization in disposable containers first. Start the production stack only after the checks pass.

```bash
node scripts/check-production-deployment.mjs --integration
docker compose -p haoz-prod --env-file .env -f deploy/docker-compose.prod.yml up -d --build --wait
```

Expose HTTPS only. Check `/admin/`, `/api/login/getCaptcha`, authenticated routes under `/admin/openwork/` and `/login`. Exercise the actual sign-in callback, code exchange, file upload and streaming through `/v1/kb/ask`. Verify the owner account and remove bootstrap passwords after installation.

### Optional email codes

Production requests and verification return HTTP 503 until configured. Set `MAIL_HOST`, `MAIL_PORT` (default 465), `MAIL_USERNAME` (the sender address) and `MAIL_PASSWORD` in the separate environment file. Set `OPENWORK_AUTH_OTP_ENABLED=true` and recreate the backend. The default transport uses implicit TLS with certificate and hostname verification. Development simulates codes when delivery is off.

Verify receipt in an active employee’s test inbox. Requests are limited to one per address per 60 seconds. Codes expire after five minutes or five incorrect attempts. SMTP rejection returns 503. Unknown accounts get the same acknowledgment as accepted requests to protect the employee directory. Confirm actual receipt, bounce handling, outbound rate limits and the client flow before rollout.

### Optional enterprise sign-in

1. Verify control of the email domain. In production, set `openwork.sso.public-origin` in the read-only policy directory’s `application-prod.yaml` to the external HTTPS origin, such as `https://work.example.org`. Omit paths, credentials and query parameters. HTTP is limited to loopback in development.
2. Set up the OIDC provider with enforcement off. Register the public origin followed by `/v1/auth/sso/oidc/{providerId}/callback` at your identity provider. Use `data.id` from the save response or `providerId` from discovery. The issuer must match exactly. Re-enter an existing client secret when changing the issuer, client or token endpoint.
3. The default is RS256 with JWKS. Use authorization code, PKCE S256, nonce and a single audience. Require `sub`, `iat`, `exp`, `email` and boolean `email_verified=true`. Configured client secrets are sent in the token request form. Only for clients explicitly registered with HS256, set `extraConfig.id_token_signed_response_alg` to `HS256` via the admin API and use an independent high-entropy secret of at least 32 bytes. The token cannot switch algorithms.
4. Enter a work email on the sign-in page and choose enterprise sign-in in the original tab. New accounts use one member seat. Existing accounts must already be active members of this organization. Verify the callback, sign-out, deactivation and recovery before enabling enforcement. Enforcement blocks new password and email-code sign-ins for the domain. Revoke existing sessions separately if needed.

Accounts still rely on email matching. Review provider administration, domain ownership and email reuse. Validate multi-organization identities, email reassignment and vendor compatibility separately. SAML is a configuration placeholder.

### Inference and retention

Knowledge chat is off by default. After enabling it for an organization, configure `openwork.kb.retention.days[organizationId]` and `openwork.kb.inference.rules` in the policy directory’s `application-prod.yaml`. Specify organization, collection, data classification, purpose, provider, model and destination. Only send content to approved destinations. Test retrieval, questions, history and revocation with authorized and unauthorized members before rollout.

### Upgrades, backups and desktop compatibility

- [Bootstrap SQL](./deploy/bootstrap-postgres.sql) is for empty PG17 volumes. The runtime account does not run DDL. Isolate failed volumes. Never mount an existing PG16 volume directly or discard the original volume. Plan a write freeze, backups, incremental migrations by schema and a recovery rehearsal for existing installations.
- Keep a single backend writer. Back up the database, `/app/kb-files` and file location manifest together. Store keys separately. Any rollback target must enforce current permissions.
- After sign-in, the server first checks whether the organization has enabled knowledge chat. If disabled, requests return HTTP 403. If enabled, questions and history requests without `X-Work-Contract: managed-v1` return HTTP 426. Both sides must still verify grants and acknowledgements. A new client stops on an incompatible manifest without reusing old grants or switching to a personal model.
- Use the [Haoz desktop build configuration](./client/apps/desktop/electron-builder.haoz.yml). Its app ID differs from `electron-builder.enterprise.yml`. The packages are not interchangeable for upgrades. The previous supported release remains unconfirmed. Use approved signed packages, keep public updates disabled and reserve `0.0.0-dev` for development.
- During a pilot, record domain and certificate checks, OS and architecture, versions, package provenance and signature results. Verify sign-in callbacks, settings after restart, upgrades and data handling after uninstall on real endpoints. Web screenshots do not establish desktop release readiness.

## Verification

After installing both sets of dependencies, run the client license checks, deployment checks, workspace checks and both builds. Install Helm to include chart rendering in the client checks.

```bash
node client/scripts/check-mit-compliance.mjs
node scripts/check-production-deployment.mjs
pnpm --dir client run check
pnpm --dir client run build:web
pnpm --dir admin-web test
pnpm --dir admin-web run typecheck
pnpm --dir admin-web run build:prod
```

Use Bash, local Docker, OpenSSL, Python 3.9+, a JDK and Maven to run the [isolated backend suite](./scripts/test-backend-isolated.sh). It needs no `.env` or existing database. The script starts disposable PG17 and Redis containers on loopback ports, initializes the four schemas and cleans up the containers and temporary knowledge directory on exit. Redact module reports in `target/surefire-reports/` before sharing. Use `--offline` with a populated Maven cache.

```bash
scripts/test-backend-isolated.sh
python3 scripts/check-maven-licenses.py
```

With the same sample data, verify that an authorized employee can open the source, an unauthorized or revoked member cannot read it, and an administrator can match usage to the run ID. In legacy mode, also verify one-time approval, denial and what the requester sees.

### Local release checks

Use Gitleaks 8.24.3 or a compatible version on your PATH. Confirm the local `origin/main` reference is current. After building both Web apps, run the production package step and the checks below from a clean checkout.

```bash
mvn -f backend/pom.xml -Pprod -DskipTests package
node scripts/check-release.mjs --base origin/main --admin admin-web/dist --client client/apps/app/dist --jar backend/sa-admin/target/sa-admin-prod-*.jar
```

The script checks the entire pending commit range, bilingual screenshots, workspace boundaries, packaging filters and the [third-party notices](./THIRD_PARTY_NOTICES.md). Add `--staged` to include an isolated staged batch, then run it again after committing. It does not contact GitHub or push changes. The separate backend suite, production deployment tests and signed installer checks still apply.

## Roadmap

- **Managed pilot** covers knowledge chat, citations, templates, script-free skills, sync acknowledgements and cost review. Organization settings control availability.
- **Further validation** is needed for natural-language data queries and knowledge graphs. Both have partial implementations and remain outside the managed workflow shown here. Desktop signing, upgrades and recovery need endpoint testing.
- **Future directions** include cross-device memory, sensitive data controls, more workplace integrations and model evaluation. No release date or version is committed here.

## License and acknowledgements

Haoz Work uses the [MIT license](./LICENSE). The client builds on the MIT portions of [OpenWork](https://github.com/different-ai/openwork), retains the [client license](./client/LICENSE) and excludes the upstream `ee/` directory. The Java backend and admin console build on [SmartAdmin](https://github.com/1024-lab/smart-admin). The root license records the upstream revisions and copyright notices.

Distributions must retain applicable licenses and third-party notices for the dependencies they ship, including Apache Commons CSV 1.11.0 (Apache-2.0) and eventsource-parser 3.1.1 (MIT). Manually review dependencies whose licenses the scanner cannot identify.
