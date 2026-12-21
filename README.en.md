<div align="center">

# Haoz Work

**Enterprise AI Collaborative Workbench rebuilt from OpenWork (MIT Client) & SmartAdmin 3.x (MIT Admin Core)**

[![Java](https://img.shields.io/badge/Java-17-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.4-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Vue 3](https://img.shields.io/badge/Admin%20Web-Vue%203%20%2B%20AntDV%204-42b883?logo=vuedotjs)](https://vuejs.org/)
[![Electron](https://img.shields.io/badge/Client-React%20%2B%20Electron-47848F?logo=electron)](https://www.electronjs.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791?logo=postgresql)](https://www.postgresql.org/)
[![WebSocket](https://img.shields.io/badge/Relay-WebSocket%20%2B%20Redis-blue)](#3-enterprise-device-management--websocket-reverse-relay)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](#open-source-compliance--acknowledgments)

[简体中文](./README.md) · **English**

<br />

<img src="./docs/images/admin-dashboard.png" width="840" alt="Haoz Work Redesigned Enterprise Control Plane & AI Gateway Overview" />

</div>

---

## Overview

**Haoz Work** is a self-hosted enterprise AI collaborative workbench engineered via clean-room reconstruction of two mature MIT-licensed open-source projects:

- **Workbench Client (from the pure-MIT portion of [`different-ai/openwork`](https://github.com/different-ai/openwork))**: All commercial `ee/` directories are physically removed and verified by an automated compliance gate. Both Electron desktop and Web clients feature **100% Simplified Chinese localization**, native integration with our control plane auth, unified model catalog, controlled gateway keys, DeepSeek-inspired usage analytics, and an encrypted WebSocket reverse-relay client.
- **Backend & Enterprise Console (built on [`lab1024/smart-admin`](https://github.com/1024-lab/smart-admin) 3.x MIT core)**: Clean-room **Java 17 + Spring Boot 3.5 + MyBatis-Plus + PostgreSQL 17 + Redis** implementation of the **Enterprise Control Plane (`openwork-den`)**, **Multi-Protocol AI Model Gateway (`openwork-gateway`)**, and **Endpoint Device Management & WebSocket Reverse Relay (`openwork-den/relay`)**, paired with a completely redesigned, de-templated Vue 3 enterprise console.

> In one sentence: **zero-friction AI workspace for every employee** (no personal API keys, direct local file collaboration, permission-scoped company knowledge & business tools) paired with **enterprise-grade governance for IT** (identities, desktop policies, model access, cost quotas, endpoint devices, and audit logs).

---

## Why Rebuild on OpenWork + SmartAdmin?

| Dimension | Official OpenWork EE | Haoz Work (This Project) |
|---|---|---|
| **License & Compliance** | `ee/` uses a commercial license for >5 seats | **100% MIT-compliant**, `ee/` physically stripped with automated compliance scanning |
| **Backend Stack** | TypeScript / Node control plane | **Java 17 + Spring Boot 3.5 + PostgreSQL 17 + Redis**, tailored for enterprise ops |
| **Admin Console UX** | Separate Den Web console | **Completely redesigned UI**: 4 switchable enterprise themes, 2.5D holographic AI gateway login, `@phosphor-icons/vue` iconography |
| **Chinese Localization** | English default with 70%+ missing CN strings | **Simplified Chinese default**, 3,095+ i18n entries and hardcoded view localization |
| **AI Gateway & Billing** | Hosted gateway | **Self-hosted multi-protocol gateway**: OpenAI Chat/Responses, Anthropic, Gemini SSE streaming + Fallback + Key rotation + DeepSeek-style usage governance |
| **Endpoint & Relay Control** | Hosted device control plane | **Self-hosted device registry + Spring WebSocket reverse relay + Redis Pub/Sub routing**, with instant force-disconnect & live Ping probe |

---

## Feature Highlights

### 1. Redesigned Enterprise Console & Multi-Theme Design System

- **2.5D Holographic AI Gateway Login**: Aurora Glass 3D spotlight paired with an original 2.5D holographic AI gateway core animation, synchronized across all 4 enterprise themes.
- **4 Switchable Enterprise Themes**: Instant top-bar switching across **Obsidian**, **Editorial**, **Cobalt**, and **Midnight** theme presets.
- **Real-Time Operations Dashboard**: Aggregates 30-day token usage, online upstream providers / published models, organization seats, pending security & quota approvals, and live audit events.

<p align="center">
  <img src="./docs/images/admin-login.png" width="840" alt="Haoz Work Aurora Glass 2.5D Holographic Login Page" />
</p>

---

### 2. Enterprise Control Plane (`openwork-den`)

- **Multi-Tenant Organizations & RBAC**: Organization provisioning, seat limits, member invitations, `owner` / `admin` / `member` roles, password resets, and instant revocation.
- **Enterprise Authentication**: Email/password sign-in, desktop/web one-time handoff codes (`ow_hnd_*`), Redis-backed 6-digit email OTP with rate limiting, and **generic OIDC SSO** (domain discovery, PKCE verification, JIT provisioning).
- **Desktop Security Policies**: Versioned rollout of sandbox-only enforcement, blocking personal LLM API keys, and custom workspace branding.
- **Managed MCP Connections**: Presets, one-click capability discovery (with SSRF protection blocking cloud metadata & private CIDRs), connectivity probing, AES-256-GCM shared credentials, and member OAuth2 PKCE.
- **Enterprise Plugin Marketplace & Library Sync**: Publish/archive/restore internal plugins, bind managed MCPs, fine-grained role/member access control, and cloud sync for personal libraries (`/v1/me/library`).
- **Governance & Compliance**: High-risk tool approval queue and full control-plane audit logs.

---

### 3. Enterprise Device Management & WebSocket Reverse Relay

- **Organization-Wide Endpoint Registry**: Desktop clients report automatically every 5 minutes (10-minute online window). Admins can filter by clickable status cards (Total / Online / Offline / Disconnected), member, or keyword, and inspect up to 200 recent device lifecycle events.
- **Organization Remote Access Ceiling**: Enforce an org-wide ceiling—**Off (strictest)** / **Created tasks only (`created`)** / **All sessions (`all`)**. Local client toggles are capped and locked in real time by the organization ceiling.
- **Spring WebSocket Reverse Relay + Redis Pub/Sub Cross-Node Routing**:
  - `/v1/relay/ws` enforces Den JWT auth, device ownership, active status, and org policy during handshake; supports 30s `ping/pong` heartbeats, 90s idle eviction, and 1s→30s exponential backoff reconnection;
  - `POST /v1/relay/devices/{deviceId}/dispatch` routes remote commands over Redis Pub/Sub and streams chunks back via SSE;
  - Built-in **Connectivity Probe (Ping)** in the admin device drawer measures real round-trip latency (ms) and local server readiness over the live WebSocket tunnel.
- **Force-Disconnect Closed Loop**: Admin force-disconnect broadcasts `force_disconnect` over Redis to drop active WebSockets immediately and blocks subsequent heartbeats with `403 computer_disconnected` to prevent auto-revival, while supporting admin restore and audit logging.

<p align="center">
  <img src="./docs/images/admin-devices.png" width="840" alt="Enterprise Device Management Registry, Live WebSocket Relay Status and Real-Time Ping Probe" />
</p>

---

### 4. Multi-Protocol AI Gateway & DeepSeek-Style Usage Governance (`openwork-gateway`)

- **4 Native Streaming Protocols**: OpenAI Chat Completions, OpenAI Responses API (`/responses`), Anthropic Messages, and Google Gemini (`:generateContent` / `:streamGenerateContent`) with zero-buffer SSE passthrough.
- **Key Isolation & One-Click Model Discovery**: Upstream API keys are encrypted at rest with AES-256-GCM and never echoed. Admins fetch available models directly from upstream providers and batch-publish enterprise aliases (`gwm_*`), while clients only receive scoped gateway keys (`ow_gw_*`).
- **Fine-Grained Model Access & Member OAuth**: Precedence rules (`Member > Role > Organization`) with real-time 403 enforcement; supports both org-managed keys and per-member OAuth upstream credentials.
- **Resilience & Key Rotation**: Automatic **multi-upstream fallback** on pre-first-byte timeouts, HTTP 5xx, or 429; online **master key rotation** across all 6 encrypted tables.
- **DeepSeek-Inspired Usage & Quota Governance (Admin + Client)**:
  - Admin Console: Org quota progress bar, estimated cost card, GMT+8 daily ECharts trends (Tokens / Cost / Requests), CNY/USD toggle, CSV export, per-member quota overrides, and quota reset approvals;
  - Client: Human-readable model names, 14-day daily token bar chart, CNY/USD toggle, live quota limits & technical details, and an always-available "Request Quota Reset" workflow.

<p align="center">
  <img src="./docs/images/admin-gateway.png" width="840" alt="Upstream AI Providers and Model Catalog Management" />
</p>

<p align="center">
  <img src="./docs/images/admin-usage.png" width="840" alt="DeepSeek-Inspired Admin Usage Analytics and Quota Governance" />
</p>

<p align="center">
  <img src="./docs/images/client-usage.png" width="840" alt="Redesigned Client Usage and Quota Dashboard" />
</p>

<p align="center">
  <img src="./docs/images/client-home.png" width="840" alt="Haoz Work Desktop Workbench and Enterprise Model Selector" />
</p>

---

## Architecture & Repository Layout

```mermaid
flowchart LR
    Admin["Enterprise Admin\nadmin-web (Vue 3 / 8081)"] -->|"Orgs / Policies / Models / MCP / Plugins / Approvals / Devices & Ping"| Backend["sa-admin (Spring Boot 3.5 / 1024)\nopenwork-den + openwork-gateway + relay"]
    Client["Employee Workbench\nElectron Desktop / Web (5173)"] -->|"1. Auth/OIDC & Policy/Catalog/Heartbeat Sync"| Backend
    Client -->|"2. Streaming Inference via ow_gw_*"| Backend
    Client <-->|"3. wss:// /v1/relay/ws Reverse Relay"| Backend
    Backend -->|"4. Access/Quota/Billing/Fallback\nIn-memory Key Decryption"| Upstream["Upstream LLMs\nOpenAI / DeepSeek / Claude / Gemini"]
    Backend --> PG[("PostgreSQL 17\nsmart_admin / den / gateway / knowledge")]
    Backend --> Redis[("Redis\nSessions / OTP / PKCE / Rate-limit / PubSub Relay")]
```

| Directory | Responsibility | Stack |
|---|---|---|
| `backend/sa-base` | SmartAdmin core utilities & PostgreSQL JSONB handlers | Java 17 · Spring Boot 3.5.4 · MyBatis-Plus 3.5.12 |
| `backend/openwork-common` | Multi-version AES-256-GCM crypto, ULID generator, shared context & exceptions | Java 17 |
| `backend/openwork-den` | Control plane (orgs, auth/OIDC, policies, MCP, plugins, approvals, audit, devices & WebSocket relay) | Spring Boot · Spring WebSocket · PostgreSQL (`den`) · Redis |
| `backend/openwork-gateway` | AI model gateway (4-protocol SSE streaming, model access, fallback routes, metering) | Spring Boot · `HttpClient` · PostgreSQL (`gateway`) |
| `backend/sa-admin` | Unified runnable entrypoint & admin APIs (`ResponseDTO` + Sa-Token) | Spring Boot executable JAR |
| `admin-web/` | Redesigned enterprise console (11 dedicated AI workbench modules & 4 themes) | Vue 3 · TypeScript · Vite · Ant Design Vue 4 · ECharts · Phosphor Icons |
| `client/` | Pure-MIT client (React UI + Electron shell + `RelayClient` + local `openwork-server`) | React · TypeScript · Electron · pnpm workspace |
| `sql/postgresql/` | Versioned SQL per domain (`smart_admin/`, `den/`, `gateway/`, `knowledge/`) | PostgreSQL 17 (zero cross-schema FKs) |
| `deploy/` | Docker Compose deployment templates | Docker Compose |

---

## Quick Start

### 1. Prerequisites

| Dependency | Minimum Version | Purpose |
|---|---|---|
| **JDK** | 17+ (17 or 21 recommended) | Build & run Java backend |
| **Maven** | 3.9+ | Multi-module build & tests |
| **PostgreSQL** | 17 + pgvector + pg_trgm | `smart_admin`, `den`, `gateway`, and `knowledge` schemas |
| **Redis** | 6+ | Sessions, OTP, OAuth PKCE, RPM rate-limiting, WebSocket Pub/Sub relay |
| **Node.js & pnpm** | Client: Node `>=24.22.1 <25`, project-pinned pnpm | Build & run `admin-web` and `client` |
| **Bun** | 1.2+ (Electron desktop only) | Bundle embedded `openwork-server` |

### 2. Clone & Configure Environment

```bash
git clone https://github.com/zhanghao8686/haoz-work.git
cd haoz-work

cp .env.example .env
# Generate a different 32-byte Base64 key for each OPENWORK_CRYPTO_*_KEY_V1 in .env.example:
openssl rand -base64 32
```

### 3. New Installations Only

Use distinct passwords for the superuser, migrator and application. Choose unused local database and Redis ports. Local Redis listens on loopback without a password. Export `DB_MIGRATOR_PASSWORD` and `DB_PASSWORD` into your shell before running the initialization script. For a non-container backend, point `OPENWORK_KB_STORAGEDIR` to an existing private directory (absolute path, mode `0700`).

```bash
docker compose -p haoz-dev --env-file .env -f deploy/docker-compose.yml up -d --wait
PG_CONTAINER=haoz-work-postgres scripts/init-local-db.sh
```

For a separate, approved **fresh** deployment, use `deploy/docker-compose.prod.yml` with a distinct project name, password-protected Redis and the variables in `.env.example`. Set `HAOZ_TLS_DIR` to a directory containing `fullchain.pem` and `privkey.pem`. Use `HAOZ_POLICY_DIR` for externally approved Spring configuration. Remove bootstrap credentials after verifying the first organization and administrator. The console is at `/admin/` over HTTPS. Run `node scripts/check-production-deployment.mjs --integration` in an isolated environment. See [deployment details](README.md#3-首装与部署).

Never mount a PG16 data volume into PG17 or replay `deploy/bootstrap-postgres.sql` on an existing installation. Stop writes, back up the database and original files with their manifests, and verify incremental migrations in each domain separately. Keep keys separate. Enterprise packages require an approved signed distribution and do not use public update feeds.

Managed knowledge chat requires `managed-v1` on both ends. Older clients must upgrade before asking or reopening a managed turn (HTTP 426); incompatible inventories must not fall back to personal models. The Haoz and upstream enterprise configurations have different app IDs. Do not treat them as interchangeable upgrades. The development build is not an approved installer. See the [compatibility and license checklist](README.md#3-首装与部署) before testing a supported upgrade.

### 4. Run Backend (`1024`), Admin Console (`8081`), and Client (`5173`)

```bash
# Backend
set -a && source .env && set +a
mvn -f backend/pom.xml -DskipTests package
java -jar backend/sa-admin/target/sa-admin-dev-1.0.0-SNAPSHOT.jar

# Admin Web (in a new terminal)
cd admin-web && pnpm install && pnpm run dev

# Client Web (in a new terminal)
cd client && pnpm install && pnpm --dir apps/app run dev
```

---

## Verification & Compliance Gates

```bash
# 1. MIT compliance scan (zero ee/, zero @openwork-ee/, zero official telemetry)
node client/scripts/check-mit-compliance.mjs

# 2. Backend suite and Maven license screening (isolated environment only)
set -a && source .env && set +a
mvn -f backend/pom.xml -pl sa-admin -am test
python3 scripts/check-maven-licenses.py

# 3. Client TypeScript typecheck & RelayClient unit tests
cd client/apps/app && pnpm typecheck && node --test tests/relay-client.test.ts

# 4. Admin console production build
cd admin-web && pnpm run build:prod
```

---

## Roadmap

- [x] **V1.0 · Enterprise Control Plane**: Multi-tenant orgs, Password/OTP/OIDC SSO, desktop policies, managed MCP (SSRF-safe discovery, shared/member OAuth), enterprise plugin marketplace, library sync, tool approvals, audit logs.
- [x] **V1.0 · Multi-Protocol AI Gateway**: OpenAI Chat/Responses, Anthropic, Gemini streaming passthrough, one-click model discovery, fine-grained access rules, member OAuth upstream credentials, multi-upstream fallback, online master key rotation, quotas & reset approvals.
- [x] **V1.5 · Console Redesign & DeepSeek-Style Usage Governance**: De-templated UI, 4 switchable enterprise themes, 2.5D holographic login, dual-side usage analytics with ECharts trends, CNY/USD toggle, and CSV export.
- [x] **V1.6 · Endpoint Device Management & WebSocket Reverse Relay**: Auto-registration & 10-minute online window, org remote-access ceiling, Spring WebSocket `/v1/relay/ws` + Redis Pub/Sub cross-node routing, SSE dispatch, admin Ping probe, and instant force-disconnect closed loop.
- [ ] **V2.0 · Permission-Aware Enterprise Knowledge Base & Long-Term Memory (Planned)**: Company-wide knowledge hub built on PostgreSQL 17 + `pgvector` hybrid retrieval (Vector + BM25 RRF) with tenant/role pre-filtering, verifiable source citations, built-in MCP exposure, and cross-device personal long-term memory.
- [ ] **V2.1 · AI Gateway Guardrails & Cost Optimization (Planned)**: Streaming bidirectional DLP masking for everyday office safety (auto-masking PII & secrets with seamless sliding-window restoration), prompt-injection & custom enterprise keyword filtering, Redis semantic caching, and end-to-end Tracing.
- [ ] **V2.2 · Natural-Language Business Analytics (Governed Text-to-SQL) (Planned)**: Enables non-technical teams (ops, product, leadership) to query business metrics in plain language via read-only MySQL/PG connections, SQL AST read-only validation, schema metadata injection, and auto-`LIMIT` guardrails exposed over MCP.
- [ ] **V2.3 · Enterprise Expert Marketplace & Feishu/WeCom Bots (Planned)**: Turn recurring workflows (weekly reports, meeting notes, contract review) into one-click role experts / digital workers with Human-in-the-Loop approval resume and Feishu/WeCom bots powered by the WebSocket reverse relay.
- [ ] **V3.0 · Cloud Sandboxes & Model Eval Center (Long-Term)**: Cloud container sandboxes, 24/7 scheduled automations, and automated multi-model evaluation (Eval).

---

## Open-Source Compliance & Acknowledgments

Licensed under the **MIT License** with strict clean-room boundaries:

- Thanks to [**different-ai/openwork**](https://github.com/different-ai/openwork) (MIT) for the desktop AI Agent workbench UI and local engine architecture. Only its pure-MIT client is used; all `ee/` code is physically removed.
- Thanks to [**1024-lab/smart-admin**](https://github.com/1024-lab/smart-admin) (MIT) for the Java 17 + Spring Boot 3 + Vue 3 enterprise admin foundation.
