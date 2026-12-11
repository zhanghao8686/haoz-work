<div align="center">

# Haoz Work

**Enterprise AI Collaborative Workbench — Built by Re-architecting OpenWork (MIT Client) with SmartAdmin 3.x (MIT Admin Foundation) in Java 17**

[![Java](https://img.shields.io/badge/Java-17-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.4-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Vue 3](https://img.shields.io/badge/Admin%20Web-Vue%203%20%2B%20AntDV%204-42b883?logo=vuedotjs)](https://vuejs.org/)
[![Electron](https://img.shields.io/badge/Client-React%20%2B%20Electron-47848F?logo=electron)](https://www.electronjs.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791?logo=postgresql)](https://www.postgresql.org/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](#licensing--acknowledgements)

[简体中文](./README.md) · **English**

<br />

<img src="./docs/images/client-home.png" width="820" alt="Haoz Work localized desktop workspace and enterprise model picker" />

</div>

---

## Overview

**Haoz Work** is a self-hosted, 100% MIT-compliant enterprise AI collaborative workbench crafted from two mature MIT open-source foundations:

- **Client (`client/`, based on the MIT core of [`different-ai/openwork`](https://github.com/different-ai/openwork))**: Physically strips out the proprietary `ee/` directory, provides complete Simplified Chinese localization (alongside built-in i18n locales), and connects seamlessly to our self-hosted control plane for sign-in, model catalog sync, gateway key issuance, and real-time usage dashboards.
- **Backend & Admin Console (`backend/` & `admin-web/`, based on [`lab1024/smart-admin`](https://github.com/1024-lab/smart-admin) 3.x MIT)**: Clean-room implementation of the **Enterprise Control Plane (`openwork-den`)** and **AI Model Gateway (`openwork-gateway`)** in **Java 17 + Spring Boot 3.5 + MyBatis-Plus + PostgreSQL 17 + Redis**, natively integrated into SmartAdmin's Vue 3 + Ant Design Vue 4 RBAC admin portal.

> In short: employees get zero-config access to company-approved LLMs, managed MCP servers, and internal plugins without ever handling raw upstream API keys — while IT admins control **identity, desktop policies, model access, cost budgets, and audit trails** from one console.

---

## Why Re-architect OpenWork with SmartAdmin?

| Dimension | Official OpenWork EE | Haoz Work (This Project) |
|---|---|---|
| **Commercial License** | `ee/` uses a non-MIT source-available license (paid beyond 5 users) | **100% MIT across the entire monorepo**, zero `ee/` code, enforced by automated compliance script |
| **Backend Stack** | TypeScript / Node control plane | **Java 17 + Spring Boot 3.5 + PostgreSQL 17 + Redis**, ideal for enterprise Java engineering teams |
| **Admin Portal** | Standalone Den Web | **Integrated with SmartAdmin 3.x** (RBAC menus, org/member management, system configs, audit logs) |
| **Localization** | English default with partial translations | **Full Simplified Chinese localization** (3,095+ i18n keys + hardcoded React UI sweep) + English support |
| **AI Model Gateway** | Hosted gateway | **Self-hosted multi-protocol gateway**: OpenAI Chat/Responses, Anthropic, Gemini streaming + fallback + key rotation |

---

## Key Features

### 1. Enterprise Control Plane (`openwork-den`)

- **Multi-Tenant Organizations & RBAC**: Organization provisioning, seat limits, member invitations, roles (`owner` / `admin` / `member`), password reset, and instant session revocation.
- **Enterprise Authentication**: Email/password, desktop/web handoff codes (`ow_hnd_*`), Redis-backed 6-digit email OTP with rate limiting, and **generic OIDC SSO** (automatic domain discovery, PKCE, `id_token` verification, and JIT member provisioning).
- **Desktop Security Policies**: Versioned policy publishing for sandbox-only enforcement, blocking personal API keys, and custom client branding.
- **Managed MCP Connections**: Presets, one-click capability discovery with SSRF protection, health checks, organization-shared AES-256-GCM credentials, and per-member OAuth2 PKCE flows.
- **Enterprise Plugins, Marketplaces & Personal Library**: Plugin lifecycle (publish/archive/restore), MCP binding, role/user-level access grants, internal marketplaces, and cloud-synced personal library (`/v1/me/library`).
- **Governance & Compliance**: Centralized high-risk tool approval queue (`pending` / `approved` / `rejected`) and full control-plane audit logging.

<p align="center">
  <img src="./docs/images/admin-policy.png" width="760" alt="SmartAdmin desktop security policy console" />
</p>

---

### 2. Enterprise AI Model Gateway (`openwork-gateway`)

- **4 Native Streaming Protocols**: OpenAI Chat Completions, OpenAI Responses API (`/responses`), Anthropic Messages, and Google Gemini (`:generateContent` / `:streamGenerateContent`) with zero-buffer SSE streaming.
- **Key Isolation & Upstream Model Discovery**: Real upstream API keys are encrypted at rest with versioned AES-256-GCM and never echoed; admins can **discover upstream models in one click** and batch-import them under enterprise `gwm_*` aliases while clients only receive scoped `ow_gw_*` gateway keys.
- **Granular Model Access & Per-Member OAuth**: Fine-grained `user > role > org_all` visibility and call rules (enforced with HTTP 403 at proxy time), plus both `org_api_key` and `member_oauth` upstream authentication modes.
- **High Availability & Security Ops**: **Multi-upstream automatic fallback** (transparently switches to backup providers on pre-first-byte timeout, connection error, or HTTP 5xx/429) and **online master key rotation** across all 6 encrypted tables.
- **Metering, Rate Limiting & Quota Approvals**: Real-time RPM limiting, daily/monthly token & cost caps, async idempotent token metering, in-app member usage dashboards, and self-service quota reset requests with admin approval.

<p align="center">
  <img src="./docs/images/admin-gateway.png" width="820" alt="SmartAdmin upstream model providers and catalog" />
</p>

<p align="center">
  <img src="./docs/images/client-usage.png" width="820" alt="Client real-time usage and quota dashboard" />
</p>

---

## Architecture & Repository Layout

```mermaid
flowchart LR
    Admin["Enterprise Admin\nadmin-web (Vue 3 / 8081)"] -->|"Orgs / Policies / Models / MCP / Plugins / Approvals"| Backend["sa-admin (Spring Boot 3.5 / 1024)\nopenwork-den + openwork-gateway"]
    Client["Employee Workbench\nElectron Desktop / Web (5173)"] -->|"1. Auth / OIDC & Catalog Sync"| Backend
    Client -->|"2. Streaming Inference with ow_gw_*"| Backend
    Backend -->|"3. Access / Quota / Fallback\nIn-memory Key Decryption"| Upstream["Upstream LLMs\nOpenAI / DeepSeek / Claude / Gemini"]
    Backend --> PG[("PostgreSQL 17\nsmart_admin / den / gateway")]
    Backend --> Redis[("Redis\nSessions / OTP / PKCE / RPM")]
```

| Path | Role | Tech Stack |
|---|---|---|
| `backend/sa-base` | SmartAdmin shared core & PostgreSQL JSONB handlers | Java 17 · Spring Boot 3.5.4 · MyBatis-Plus 3.5.12 |
| `backend/openwork-common` | Multi-version AES-256-GCM crypto, ULID, request context | Java 17 |
| `backend/openwork-den` | Enterprise control plane (`den` schema) | Spring Boot · PostgreSQL · Redis |
| `backend/openwork-gateway` | Multi-protocol streaming AI gateway (`gateway` schema) | Spring Boot · Java `HttpClient` · PostgreSQL |
| `backend/sa-admin` | Unified runnable application & admin APIs (`ResponseDTO` + Sa-Token) | Spring Boot executable JAR |
| `admin-web/` | Enterprise admin portal (with 10 dedicated AI workbench pages) | Vue 3 · TypeScript · Vite · Ant Design Vue 4 |
| `client/` | Pure MIT client (React UI + Electron shell + local `openwork-server`) | React · TypeScript · Electron · pnpm workspace |
| `sql/postgresql/` | Idempotent PostgreSQL DDL scripts (`smart_admin/`, `den/`, `gateway/`) | PostgreSQL 17 (zero cross-schema FKs) |
| `deploy/` | Docker Compose deployment templates | Docker Compose |

---

## Quick Start

### 1. Prerequisites

- **JDK 17+** & **Maven 3.9+**
- **PostgreSQL 17** (15+ compatible) & **Redis 6+**
- **Node.js 22+** & **pnpm 10/11**
- **Bun 1.2+** (required only when building/running the Electron desktop shell's `openwork-server`)

### 2. Clone & Configure Environment

```bash
git clone https://github.com/zhanghao8686/haoz-work.git
cd haoz-work
cp .env.example .env
```

Fill in your local PostgreSQL / Redis settings in `.env` and set a 32-byte Base64 master encryption key for `OPENWORK_MASTER_KEY_V1`:

```bash
openssl rand -base64 32
```

### 3. Initialize PostgreSQL Schemas

Create database `haoz_work` and role `openwork_app`, then execute the idempotent SQL scripts in order:

```bash
psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/smart_admin/V1__smart_admin_core.sql
psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/smart_admin/V2__openwork_admin_menus.sql
psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/smart_admin/V3__smart_admin_support_tables.sql
psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/smart_admin/V4__smart_admin_system_menus.sql
psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/smart_admin/V5__openwork_full_parity_menus.sql

psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/den/V1__den_core.sql
psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/den/V2__den_full_parity.sql

psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/gateway/V1__gateway_core.sql
psql -U postgres -d haoz_work -v ON_ERROR_STOP=1 -f sql/postgresql/gateway/V2__gateway_full_parity.sql
```

### 4. Start the Backend (`http://127.0.0.1:1024`)

```bash
set -a && source .env && set +a
mvn -f backend/pom.xml -DskipTests package

OPENWORK_BOOTSTRAP_ORG_SLUG=haoz-demo \
OPENWORK_BOOTSTRAP_ORG_NAME="Haoz Work Demo" \
OPENWORK_BOOTSTRAP_OWNER_EMAIL=demo@haoz.work \
OPENWORK_BOOTSTRAP_OWNER_PASSWORD="YourDemoPassword123!" \
java -jar backend/sa-admin/target/sa-admin-dev-1.0.0-SNAPSHOT.jar
```

### 5. Start the Admin Console (`http://localhost:8081`)

```bash
cd admin-web
pnpm install
pnpm run dev
```

Sign in with `ADMIN_INIT_USERNAME` / `ADMIN_INIT_PASSWORD` from `.env`, add an upstream LLM provider (OpenAI, DeepSeek, Anthropic, Gemini), and click **Discover Models** to batch-import models into your organization catalog.

### 6. Start the Client (Web Preview or Electron Desktop)

```bash
# Option A: Web UI dev server (http://localhost:5173)
cd client && pnpm install
pnpm --dir apps/app run dev

# Option B: Full Electron Desktop App (supports local folder workspaces & live agent execution)
cd client/apps/desktop
OPENWORK_DEN_BASE_URL=http://127.0.0.1:1024 \
OPENWORK_ELECTRON_START_URL=http://localhost:5173 \
pnpm run dev
```

---

## Verification & Compliance Checks

```bash
# 1. MIT compliance gate (verifies zero ee/ files, zero @openwork-ee/ imports, zero default external telemetry)
node client/scripts/check-mit-compliance.mjs

# 2. Full 6-module Maven test suite (31 unit & integration tests)
set -a && source .env && set +a
mvn -f backend/pom.xml test

# 3. Admin console production build
cd admin-web && pnpm run build:prod
```

---

## Roadmap

- [x] **V1 — Enterprise Control Plane**: Multi-tenant orgs, password/OTP/OIDC SSO, desktop security policies, managed MCPs (discovery/SSRF guard/shared & per-member OAuth), enterprise plugin marketplaces & grants, personal library sync, tool approval queue, audit logs.
- [x] **V1 — Enterprise AI Model Gateway**: OpenAI Chat/Responses, Anthropic, Gemini streaming proxy, one-click upstream model discovery, granular model access rules, per-member OAuth upstream credentials, multi-upstream fallback routing, online master key rotation, RPM/cost quotas & reset approvals.
- [x] **V1 — Full Simplified Chinese Localization**: 3,095+ i18n keys + hardcoded React UI localization.
- [ ] **V2 — Cloud Runtime & Remote Devices (Planned)**: Hosted cloud sandbox workspaces, cloud scheduled automations, and remote device management.

---

## Licensing & Acknowledgements

Released under the **MIT License** with strict clean-room compliance:

- Built on the pure MIT client foundation of [**different-ai/openwork**](https://github.com/different-ai/openwork) (all `ee/` proprietary components physically removed).
- Built on the MIT Java 17 + Vue 3 admin foundation of [**1024-lab/smart-admin**](https://github.com/1024-lab/smart-admin).
