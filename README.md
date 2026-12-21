<div align="center">

# Haoz Work

**基于 OpenWork（MIT 客户端）与 SmartAdmin 3.x（MIT 后台底座）深度改造的企业级 AI 协同工作台**

[![Java](https://img.shields.io/badge/Java-17-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.4-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Vue 3](https://img.shields.io/badge/Admin%20Web-Vue%203%20%2B%20AntDV%204-42b883?logo=vuedotjs)](https://vuejs.org/)
[![Electron](https://img.shields.io/badge/Client-React%20%2B%20Electron-47848F?logo=electron)](https://www.electronjs.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791?logo=postgresql)](https://www.postgresql.org/)
[![WebSocket](https://img.shields.io/badge/Relay-WebSocket%20%2B%20Redis-blue)](#3-企业终端设备管理与-websocket-反向中继底座)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](#开源合规与致谢)

**简体中文** · [English](./README.en.md)

<br />

<img src="./docs/images/admin-dashboard.png" width="840" alt="Haoz Work 全新企业控制台与 AI 网关运行总览" />

</div>

---

## 项目简介

**Haoz Work** 是面向国内企业私有化部署场景打造的企业级 AI 协同工作台，由两个成熟的 MIT 开源项目深度融合与洁净室重构而成：

- **客户端侧（源自 [`different-ai/openwork`](https://github.com/different-ai/openwork) 纯 MIT 部分）**：物理剥离原仓库中受商业协议约束的 `ee/` 目录，对桌面端（Electron）与 Web 端界面进行 **100% 简体中文深度汉化**，完整打通自研控制面认证、模型目录同步、受控网关密钥签发、对标 DeepSeek 的实时用量看板，以及加密 WebSocket 反向中继客户端。
- **服务端与运营台侧（源自 [`lab1024/smart-admin`](https://github.com/1024-lab/smart-admin) 3.x MIT 底座）**：以 **Java 17 + Spring Boot 3.5 + MyBatis-Plus + PostgreSQL 17 + Redis** 洁净室独立实现了完整的**企业控制面（`openwork-den`）**、**企业 AI 模型网关（`openwork-gateway`）**与**企业终端设备管理 & WebSocket 反向中继底座（`openwork-den/relay`）**，并对管理后台进行了**彻底去模板化的全新企业级视觉重塑**。

> 一句话定位：**前台面向全员零门槛办公**（无需自备 API Key、直接操作本地工作区文件、按权限检索企业知识库与内部业务工具），**后台面向 IT 一站式企业治理**（统一管住身份、安全策略、模型权限、成本账单、终端设备与安全审计）。

---

## 为什么基于 OpenWork + SmartAdmin 改造？

| 对比维度 | 官方 OpenWork EE | Haoz Work（本项目） |
|---|---|---|
| **开源与商用合规** | `ee/` 采用非 MIT 商业许可，超 5 人生产使用需订阅 | **全仓 100% MIT 合规**，物理移除 `ee/`，内置合规门禁脚本自动扫描 |
| **后端技术栈** | TypeScript / Node 控制面 | **Java 17 + Spring Boot 3.5 + PostgreSQL 17 + Redis**，契合国内企业研发与运维栈 |
| **管理后台体验** | 独立 Den Web 控制台 | **全新企业级视觉设计**：彻底去模板化，4 套可一键切换的企业主题 + 2.5D 全息登录页 + `@phosphor-icons/vue` 图标体系 |
| **中文体验** | 默认英文，中文词条缺失 70%+ 且大量页面硬编码英文 | **默认简体中文**，全量补齐 3,095+ 国际化词条与主界面/设置页/设备页硬编码汉化 |
| **AI 网关与计量** | 托管式网关 | **私有化全协议网关**：OpenAI Chat/Responses、Anthropic、Gemini 流式透传 + 主备降级 + 密钥轮换 + 对标 DeepSeek 的用量与额度看板 |
| **终端管控与中继** | 托管式设备控制面 | **私有化终端设备台账 + Spring WebSocket 反向中继 + Redis Pub/Sub 跨节点路由**，支持一键强退防复活与 Ping 连通性探测 |

---

## 核心功能全景

### 1. 全新企业控制台与多主题视觉体系

- **2.5D 全息 AI 网关登录页**：采用极光玻璃 3D 聚光 × 原创 2.5D 全息 AI 网关核心动效，与全局 4 套企业主题实时同步。
- **4 套一键切换企业主题**：内置「极简炭黑（Obsidian）」「暖陶纸感（Editorial）」「精致钴蓝（Cobalt）」「暗夜极光（Midnight）」四套完整 CSS 变量主题，右上角随时切换。
- **真实数据运行总览首页**：首屏实时聚合近 30 天 Token 消耗、在线上游提供商/已发布模型数、组织成员数、待审批安全与提额事项及近期审计动态。

<p align="center">
  <img src="./docs/images/admin-login.png" width="840" alt="Haoz Work 全新极光玻璃与 2.5D 全息 AI 网关登录页" />
</p>

---

### 2. 企业控制面（`openwork-den`）

- **多租户组织与成员管理**：组织创建/席位控制、成员邀请、角色权限（`owner` / `admin` / `member`）、密码重置与一键吊销。
- **多种企业登录方式**：账号密码登录、桌面/Web 授权回跳与一次性授权码（`ow_hnd_*`）、Redis 邮箱 6 位 OTP 验证码登录（带防刷限频）、**通用 OIDC 企业单点登录**（按邮箱域名自动发现、PKCE 校验与首次登录自动建号入组）。
- **桌面安全策略下发**：多版本发布「强制仅沙箱模式」「禁止员工自填个人模型 Key」「自定义客户端品牌名」。
- **企业受管 MCP 连接**：预设模板、一键能力探测（内置 SSRF 防护，阻断云元数据内网地址）、连通性检测、组织共享 AES-256-GCM 加密凭据与成员个人 OAuth2 PKCE 授权。
- **企业插件市场与资料库同步**：企业插件发布/归档/恢复、绑定受管 MCP、按角色或指定成员细粒度授权、内部市场分发，以及员工个人资料库云端同步（`/v1/me/library`）。
- **合规治理**：高危工具调用集中审批队列（待审/通过/驳回）与全量控制面操作审计日志。

---

### 3. 企业终端设备管理与 WebSocket 反向中继底座

- **全组织终端设备台账**：桌面端登录后每 5 分钟自动心跳上报（10 分钟在线判定窗口），后台支持按状态卡（全部 / 在线 / 离线 / 已断开）、成员与关键词多维筛选，单设备保留最近 200 条完整活动事件流。
- **组织远程访问上限封顶**：支持全组织统一配置最高远程访问级别——**不允许远程访问（`off`，最安全）** / **仅允许发起新任务（`created`）** / **允许接管全部会话（`all`）**；员工本机 3 档开关实时受组织上限约束，越权档位自动置灰锁定。
- **Spring WebSocket 反向中继 + Redis Pub/Sub 跨节点路由**：
  - 开放 `/v1/relay/ws`，握手阶段校验 Den Token、设备归属、未强退状态及组织策略，支持 30s `ping/pong` 心跳保活、90s 超时驱逐与桌面端 1s→30s 指数退避自动重连；
  - 开放云端远程指令下发入口 `POST /v1/relay/devices/{deviceId}/dispatch`（经 Redis Pub/Sub 路由并以 SSE 流式回传分片）；
  - 后台设备详情抽屉内置 **「连通性探测（Ping）」**，实测穿透 WebSocket 中继并返回真实往返耗时（ms）与本机服务状态。
- **一键强退防复活闭环**：管理员强制下线设备时，立即经 Redis 广播 `force_disconnect` 秒级踢断在线 WebSocket，同时后续心跳返回 `403 computer_disconnected` 阻止客户端自动复活；支持管理员一键「恢复连接」或「移除设备」，全流程记入审计日志。

<p align="center">
  <img src="./docs/images/admin-devices.png" width="840" alt="企业终端设备管理台账、WebSocket 长连接状态与 Ping 真实毫秒探测" />
</p>

---

### 4. 企业 AI 模型网关与 DeepSeek 风格用量看板（`openwork-gateway`）

- **四大协议原生流式透传**：OpenAI Chat Completions、OpenAI Responses API (`/responses`)、Anthropic Messages、Google Gemini 原生协议（`:generateContent` / `:streamGenerateContent`），全链路 SSE 无缓冲透传。
- **上游密钥隔离与一键拉取模型**：真实上游 API Key 强制 AES-256-GCM 加密存库、绝不回显；支持在后台**一键从上游拉取可用模型列表**并勾选批量导入为企业统一别名（`gwm_*`）；员工端仅签发受控网关密钥（`ow_gw_*`）。
- **细粒度模型权限与成员个人 OAuth**：每个模型支持按「指定成员 > 角色 > 全组织」控制可见与调用范围（越权请求网关实时拦截 403）；上游提供商同时支持「组织托管密钥」和「成员个人 OAuth 凭据」两种模式。
- **高可用与安全运维**：支持**多上游主备自动降级（Fallback）**（首字节前遇超时/连接失败或 HTTP 5xx/429 自动无感切备用上游），支持**全库 6 张密文表主密钥在线轮换**。
- **对标 DeepSeek 的用量与额度治理（后台 + 客户端双端重做）**：
  - 管理后台：顶部额度进度条与预估费用卡、GMT+8 每日 ECharts 趋势图（支持 Tokens / 消费金额 / 请求次数切换）、CNY/USD 一键切换、CSV 明细导出、成员专属额度覆盖与提额审批；
  - 客户端：可读模型名解析、14 天每日 Token 趋势柱状图、CNY/USD 切换、真实额度限制与技术明细、常驻「申请提额 / 重置额度」入口。

<p align="center">
  <img src="./docs/images/admin-gateway.png" width="840" alt="上游模型与目录管理页面" />
</p>

<p align="center">
  <img src="./docs/images/admin-usage.png" width="840" alt="对标 DeepSeek 的后台用量信息与额度治理看板" />
</p>

<p align="center">
  <img src="./docs/images/client-usage.png" width="840" alt="新版客户端全中文用量与额度实时看板" />
</p>

<p align="center">
  <img src="./docs/images/client-home.png" width="840" alt="Haoz Work 全中文桌面工作台与企业模型选择器" />
</p>

---

## 系统架构与仓库结构

```mermaid
flowchart LR
    Admin["企业管理员\nadmin-web (Vue 3 / 8081)"] -->|"组织 / 策略 / 模型 / MCP / 插件 / 审批 / 设备强退 & Ping"| Backend["sa-admin (Spring Boot 3.5 / 1024)\nopenwork-den 控制面 + openwork-gateway 网关 + relay 中继"]
    Client["员工工作台\nElectron 桌面端 / Web (5173)"] -->|"1. 账号/OIDC 登录 & 策略/模型/心跳同步"| Backend
    Client -->|"2. 持 ow_gw_* 发起流式推理"| Backend
    Client <-->|"3. wss:// /v1/relay/ws 反向中继长连接"| Backend
    Backend -->|"4. 权限/限流/计费/主备降级\n内存解密真实 Key 转发"| Upstream["上游大模型\nOpenAI / DeepSeek / Claude / Gemini"]
    Backend --> PG[("PostgreSQL 17\nsmart_admin / den / gateway / knowledge")]
    Backend --> Redis[("Redis\n会话 / OTP / PKCE / 限流 / PubSub 跨节点中继")]
```

| 目录 | 模块定位 | 核心技术栈 |
|---|---|---|
| `backend/sa-base` | SmartAdmin 公共基础能力与 PG JSONB 处理器 | Java 17 · Spring Boot 3.5.4 · MyBatis-Plus 3.5.12 |
| `backend/openwork-common` | 多版本 AES-256-GCM 加密、ULID 生成、统一上下文与异常 | Java 17 |
| `backend/openwork-den` | 企业控制面（组织、认证/OIDC、策略、MCP、插件、审批、审计、设备管理与 WebSocket 中继） | Spring Boot · Spring WebSocket · PostgreSQL (`den` schema) · Redis |
| `backend/openwork-gateway` | AI 模型网关（全协议流式代理、模型权限、主备路由、限流计量） | Spring Boot · `HttpClient` · PostgreSQL (`gateway` schema) |
| `backend/sa-admin` | 统一运行入口与运营后台管理接口（`ResponseDTO` + Sa-Token） | Spring Boot 可执行 JAR |
| `admin-web/` | 全新设计语言的企业运营管理后台（含 11 个企业 AI 工作台专属页面与 4 套主题） | Vue 3 · TypeScript · Vite · Ant Design Vue 4 · ECharts · Phosphor Icons |
| `client/` | 纯 MIT 客户端（React UI + Electron 桌面壳 + `RelayClient` + 本地 `openwork-server`） | React · TypeScript · Electron · pnpm workspace |
| `sql/postgresql/` | 分域版本脚本（`smart_admin/`、`den/`、`gateway/`、`knowledge/`） | PostgreSQL 17（零跨 schema 外键） |
| `deploy/` | Docker Compose 部署编排模板 | Docker Compose |

---

## 快速开始（安装与本地运行）

### 1. 环境准备

| 依赖 | 最低版本 | 用途 |
|---|---|---|
| **JDK** | 17+（推荐 17 或 21） | 编译与运行 Java 后端 |
| **Maven** | 3.9+ | 后端多模块构建与测试 |
| **PostgreSQL** | 17 + pgvector + pg_trgm | `smart_admin`、`den`、`gateway`、`knowledge` 四个 schema |
| **Redis** | 6+ | 会话、OTP 验证码、OAuth PKCE、RPM 限流与 WebSocket Pub/Sub 中继路由 |
| **Node.js & pnpm** | 客户端 Node `>=24.22.1 <25`，pnpm 按项目声明 | 构建运行 `admin-web` 与 `client` |
| **Bun** | 1.2+（仅运行 Electron 桌面端需要） | 编译桌面端内置 `openwork-server` |

### 2. 克隆仓库并配置环境变量

```bash
git clone https://github.com/zhanghao8686/haoz-work.git
cd haoz-work

# 复制环境变量模板（.env 已被 .gitignore 忽略，请勿提交真实密钥）
cp .env.example .env
```

使用独立的数据库超级用户、迁移用户和运行用户密码。为 `OPENWORK_CRYPTO_MASTER_KEY_V1`、`OPENWORK_CRYPTO_TURN_KEY_V1`、`OPENWORK_CRYPTO_DIGEST_KEY_V1` 分别生成一个不同的 32 字节 Base64 密钥，并在库外妥善保管。非容器运行还需将 `OPENWORK_KB_STORAGEDIR` 指向已创建的私有绝对目录（权限 `0700`）。

```bash
openssl rand -base64 32
```

### 3. 首装与部署

**本地全新实例**：设置未占用的 `DB_PORT`、`REDIS_PORT`，本地 Redis 默认仅绑定回环地址且未启用密码。启动后向当前进程注入 `DB_MIGRATOR_PASSWORD` 和 `DB_PASSWORD`，再运行一次初始化。不要对现有数据库重放。

```bash
docker compose -p haoz-dev --env-file .env -f deploy/docker-compose.yml up -d --wait
PG_CONTAINER=haoz-work-postgres scripts/init-local-db.sh
```

**生产编排仅用于已核准的独立新环境**，不能直接用于原部署升级。显式指定独立项目名，避免和本地实例共用卷。按 `.env.example` 重新映射旧 `OPENWORK_DB_*`、`OPENWORK_REDIS_*`、`OPENWORK_PG_*` 和 `OPENWORK_ADMIN_INIT_*` 变量，设置 Redis 密码。首装才提供后台 `ADMIN_INIT_USERNAME`、`ADMIN_INIT_PASSWORD` 和 `OPENWORK_BOOTSTRAP_*` 四项，开通组织、核对负责人并移除引导密码。`HAOZ_TLS_DIR` 内放域名对应的 `fullchain.pem` 和 `privkey.pem`，`HAOZ_POLICY_DIR` 指向受控只读目录。

```bash
node scripts/check-production-deployment.mjs --integration
docker compose -p haoz-prod --env-file .env -f deploy/docker-compose.prod.yml up -d --build --wait
```

检查 `/admin/`、`/api/login/getCaptcha`、`/admin/openwork/` 下的管理接口、`/login` 和 `/v1/kb/ask`。只对外开放 HTTPS，后台与接口同源。健康检查不替代登录、换码、上传和流式联调。企业问答默认关闭：按组织核准 `managedWork.knowledgeChat`，在策略目录的 `application-prod.yaml` 配置 `openwork.kb.retention.days[组织ID]` 和 `openwork.kb.inference.rules`。模型规则须精确指定组织、库、数据级别、用途、供应商、模型与目标地址，未经批准不外发。

`deploy/bootstrap-postgres.sql` 仅在 PG17 空卷首装执行，`openwork_app` 不做 DDL。首次失败先隔离故障卷并查明原因，禁止直接挂载旧 PG16 数据卷或删除原卷。存量升级须另行停写、备份、分域核对增量及演练恢复。后端保持单写入，`/app/kb-files` 与数据库、定位清单配套备份，密钥分开保管。严禁回退到不校验新授权的版本。

Haoz Work 企业版沿用 `client/apps/desktop/electron-builder.haoz.yml`，企业升级和恢复不访问公共更新源。只允许经管理员核准的签名安装包；试点前须另验终端、协议回跳、安装升级卸载、配置保留和许可证。开发版 `0.0.0-dev` 不作为可发行版本。

| 组合 | 受管知识问答的兼容边界 |
|---|---|
| 新客户端与新服务，双方支持 `managed-v1` | 组织启用、清单同步并通过授权后方可使用。协议匹配不代表已经通过终端验收 |
| 旧客户端与新服务 | 缺少 `X-Work-Contract: managed-v1` 的问答、回看请求要求升级（HTTP 426），不降级到旧问答 |
| 新客户端与旧服务 | 不兼容的清单不应用，不沿用旧授权，不回退到个人模型 |
| 发行客户端与上一支持版本 | 尚未核定。`electron-builder.enterprise.yml` 与 `electron-builder.haoz.yml` 应用标识不同，不可直接互当升级包。核准前不迁移或覆盖旧配置 |

验收时记录域名与证书验证结果、操作系统与架构、旧版与目标版本、包来源与签名校验结果。以试点终端实际接收登录回跳、重开后配置仍在、卸载后按约定处置本地数据为准，不用浏览器跳转或开发构建代替。交付时保留 `LICENSE`、`client/LICENSE` 及实际发行包的第三方许可清单；本批直接依赖包括 Apache Commons CSV 1.11.0（Apache-2.0）与 eventsource-parser 3.1.1（MIT）。扫描未标明许可的依赖须复核，不能按 MIT 处理。

### 4. 启动后端服务（端口 `1024`）

```bash
set -a && source .env && set +a
mvn -f backend/pom.xml -DskipTests package

# 首次引导参数从已核对的环境变量读取，已存在的组织跳过
java -jar backend/sa-admin/target/sa-admin-dev-1.0.0-SNAPSHOT.jar
```

启动完成后可访问 Swagger / Knife4j 接口文档：`http://localhost:1024/doc.html`

### 5. 启动管理后台 `admin-web`（端口 `8081`）

```bash
cd admin-web
pnpm install
pnpm run dev
```

打开 `http://localhost:8081`，使用 `.env` 中配置的 `ADMIN_INIT_USERNAME` / `ADMIN_INIT_PASSWORD` 登录。进入左侧 **企业 AI 工作台 → 上游模型与目录**，添加任意上游大模型（如 DeepSeek / OpenAI / Anthropic / Gemini），点击**「从上游拉取模型」**即可一键导入组织可用模型。

### 6. 启动工作台客户端（Web 预览或 Electron 桌面端）

```bash
# 方式 A：启动前端开发服务器（端口 5173，用于 Web 预览与热更新）
cd client
pnpm install
pnpm --dir apps/app run dev

# 方式 B：启动完整 Electron 桌面端（支持选择本地文件夹工作区与真实 Agent 执行）
cd client/apps/desktop
OPENWORK_DEN_BASE_URL=http://127.0.0.1:1024 \
OPENWORK_ELECTRON_START_URL=http://localhost:5173 \
pnpm run dev
```

> Electron 开发模式若未注册 `openwork://`，登录后可主动点击「复制登录码」，再在客户端「粘贴登录码」。登录码仅可使用一次，两分钟过期，不要发给别人。

---

## 验证与合规门禁

```bash
# 1. MIT 开源合规扫描（验证零 ee/ 目录、零 @openwork-ee/ 引用、零默认官方外联）
node client/scripts/check-mit-compliance.mjs

# 2. 后端自动化测试与 Maven 依赖许可初筛（仅限隔离环境）
set -a && source .env && set +a
mvn -f backend/pom.xml -pl sa-admin -am test
python3 scripts/check-maven-licenses.py

# 3. 客户端 TypeScript 类型检查与 RelayClient 单元测试
cd client/apps/app && pnpm typecheck && node --test tests/relay-client.test.ts

# 4. 管理后台生产构建检查
cd admin-web && pnpm run build:prod
```

---

## 路线图（Roadmap）

- [x] **V1.0 · 企业控制面（块 ①）**：多租户组织、密码/OTP/OIDC SSO 登录、桌面安全策略、受管 MCP 连接（探测/SSRF 防护/共享与个人 OAuth 凭据）、企业插件市场与授权、个人资料库同步、高危工具审批、全量审计日志。
- [x] **V1.0 · 企业 AI 模型网关（块 ②）**：OpenAI Chat/Responses、Anthropic、Gemini 原生流式透传、上游一键拉取模型、细粒度模型可见权限、成员个人 OAuth 上游凭据、多上游主备自动降级（Fallback）、全库主密钥在线轮换、RPM/日/月额度控制与提额审批。
- [x] **V1.5 · 视觉重塑与 DeepSeek 风格用量治理**：全新去模板化企业控制台、4 套可一键切换的企业主题、2.5D 全息 AI 网关登录页、双端用量与额度治理看板（ECharts 趋势图、CNY/USD 切换、CSV 导出与提额审批）。
- [x] **V1.6 · 企业终端设备管理与 WebSocket 反向中继底座**：设备自动注册与 10 分钟在线窗口、组织远程访问上限封顶、Spring WebSocket `/v1/relay/ws` + Redis Pub/Sub 跨节点路由、SSE 流式转发、管理员 Ping 真实毫秒探测与秒级强退防复活闭环。
- [ ] **V2.0 · 权限感知企业知识库与长期记忆（规划中）**：面向全员的制度/产品/技术资料大脑，基于 PostgreSQL 17 + `pgvector` 实现混合检索（向量 + 全文 RRF）与租户/角色级权限预过滤、回答附带原文出处溯源、内置标准 MCP 暴露及跨设备个人长期记忆。
- [ ] **V2.1 · AI 网关安全护栏与降本提速（规划中）**：针对全员办公防泄密痛点，提供 DLP 敏感数据流式双向脱敏（手机号/身份证/银行卡/密钥自动替换与滑动窗口无感还原）、Prompt 注入与企业自定义敏感词拦截、Redis 语义缓存降本提速与全链路调用追踪（Tracing）。
- [ ] **V2.2 · 自然语言查业务数（受控 Text-to-SQL）（规划中）**：让不懂 SQL 的运营、产品与管理层直接用自然语言查数出报表，内置企业 MySQL/PG 只读直连、SQL AST 语法树只读拦截、Schema 元数据注入与自动 `LIMIT` 安全护栏，通过标准 MCP 暴露。
- [ ] **V2.3 · 岗位专家市场与飞书/企微机器人协同（规划中）**：将周报、会议纪要、合同初审等沉淀为一键可用的企业「岗位专家 / 数字员工」，支持高危工具挂起审批恢复（Human-in-the-Loop），并接入飞书/企业微信机器人（复用 WebSocket 中继底座远程唤醒电脑干活）。
- [ ] **V3.0 · 云端托管沙箱与模型评测中心（远期规划）**：云端容器沙箱工作区、7×24 定时自动化任务及多模型自动化评测对比（Eval）。

---

## 开源合规与致谢

本项目遵循 **MIT License** 开源，严格执行洁净室改造边界：

- 致谢 [**different-ai/openwork**](https://github.com/different-ai/openwork)（MIT）：提供优秀的桌面端 AI Agent 工作台前端与本地引擎架构。本项目仅使用其纯 MIT 客户端部分，已物理移除全部 `ee/` 商业代码。
- 致谢 [**1024-lab/smart-admin**](https://github.com/1024-lab/smart-admin)（MIT）：提供清晰规范的 Java 17 + Spring Boot 3 + Vue 3 企业级管理后台底座。
