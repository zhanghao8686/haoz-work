# Haoz Work

**简体中文** · [English](./README.en.md) · [MIT](./LICENSE) · [系统架构](#系统架构) · [贡献指南](./CONTRIBUTING.md) · [安全报告](./SECURITY.md)

**可私有化部署的企业 AI 工作台。** 员工在同一个对话里查制度、填模板、核对材料，管理员决定谁能用哪些资料和模型，并查看每次调用的费用。

[报销示例](#差旅报销示例) · [管理端](#管理员操作) · [截图库](#更多截图) · [快速开始](#快速开始) · [生产部署](#生产部署) · [验收](#验收)

> “2026 年 12 月到城市 A 出差，住宿费每晚的报销上限是多少？”
>
> 员工选中《住宿费管理办法》后，回答给出每晚 **400 元** 的限额和第 4 条原文。展开「使用记录」还能看到运行编号、实际模型、企业指令和知识库版本。

![员工在对话中询问城市 A 的住宿限额，下方列出原文出处和本轮使用记录](./docs/images/client-knowledge-chat.png)

本页包含 24 张产品截图，其中员工端 10 张、管理端 14 张。员工端通过 Web 界面连接本地工作区，管理端使用同一套 Java 服务。组织、账号、制度与账单均为隔离环境中的演示数据，模型应答由本地模拟服务提供。部分界面保留上游 OpenWork 名称。

## 差旅报销示例

这次出差住了 1 晚，实付 460 元，手头只有住宿发票。下面用同一份制度核对金额和凭证。

### 1. 选定制度和核对步骤

在「知识范围」选择「差旅制度库」，也可以从「知识库」把单份文档带入对话。打开「技能」，查看「差旅材料核对」的版本和步骤。这个技能只描述如何核对材料，不会执行脚本、发送邮件或提交报销单。

![差旅材料核对技能的版本、步骤和适用示例](./docs/images/client-skills.png)

### 2. 填写表单并预览问题

选择「差旅报销核对」模板，填入城市 A、2026 年 12 月 12 日、1 晚和 460 元，票据选「仅住宿发票」。点击「校验并预览」，检查将要发送的内容，再使用模板。发送前仍可补充说明。

![差旅报销核对模板，填写日期、城市、晚数、金额和票据后预览提问](./docs/images/client-prompt-template.png)

### 3. 核对金额和缺失材料

系统列出两项需要处理的问题。实付比限额高 **60 元**，已有住宿发票，还缺行程单。每项结论旁的编号指向相应条款。报销是否获批仍由企业的审批流程决定。

![核对结果指出缺少行程单、超出限额 60 元，并分别给出依据](./docs/images/client-expense-review.png)

### 4. 打开原文复核

点击「缺少行程单」旁的引用 1，右侧显示对应文件版本并高亮第 5 条。切换到引用 2，可以核对第 4 条的金额、城市和有效期。

![点击引用 1 打开住宿费管理办法，原文高亮标出发票和行程单要求](./docs/images/client-knowledge-source.png)

## 管理员操作

### 准备资料并核对可见范围

在「企业知识库」导入制度，查看解析状态、版本与分段。用员工可能提出的问题测试检索，再核对实际成员的访问范围。管理员能检索到一段话，不能据此判断所有员工都能看到它。

![企业知识库按资料主题列出文档、分段和访问范围](./docs/images/admin-knowledge.png)

### 发布企业指令、模板和技能

在「受管资源中心」维护答复规则、表单模板和无脚本技能，按组织、角色或成员授权。比如一个员工在两台设备上登录，展开该成员的回执，就能分别查看每个终端应用的版本与最近活动时间。同步回执只说明客户端接收和应用资源的状态，实际使用时还会核验权限。

![管理员查看差旅报销核对模板的成员授权及两个登录终端的版本回执](./docs/images/admin-resource-receipts.png)

### 按运行编号核对用量

在「用量信息与额度治理」按组织、日期和模型查看用量趋势。对某笔费用有疑问时，用员工提供的运行编号查找调用明细，核对用途、模型、预占金额和计量状态。待核实的预占金额不能直接算作最终费用。

![管理端按日展示组织的 Token 消耗及模型用量趋势](./docs/images/admin-usage.png)

## 功能与启用条件

| 功能 | 使用方式与边界 |
| --- | --- |
| 企业账号与桌面策略 | 组织、成员、邀请与角色管理，支持密码、OIDC 单点登录及桌面授权回跳。可选用 SMTP 邮件验证码，生产默认关闭。可下发沙箱要求、个人模型密钥限制和品牌设置。 |
| 知识问答与受管资源 | 员工按授权选择库或文件，按引用查看原文。服务端核验资源版本、用途和模型路由。提问、回看和查看原文都受权限限制。 |
| 个人资料库与企业插件 | `/v1/me/library` 按组织和个人返回可见条目。传统模式下还可见获授权的插件与 MCP 连接，管理员可以发布、归档、恢复插件和调整授权。 |
| 工具审批 | 申请人在会话里查看等待状态。有审批权的人可以允许一次或驳回，后台保留处理记录。批准一次不会授予永久权限。 |
| 模型网关与配额 | 支持 OpenAI Chat Completions、Responses、Anthropic 和 Gemini，提供流式转发、模型可见性、主备路由、密钥轮换、限流和提额审批。员工使用企业模型时无需自备上游密钥。 |
| 设备与审计 | 管理员查看设备心跳、探测连通性、强制下线并查阅审计记录。桌面端远程访问受组织上限和本机设置共同约束，支持关闭、仅新任务或全部会话。 |

**两种组织配置分开演示。** 差旅流程使用受管组织。资料库插件和工具审批使用另一家处于传统模式的组织。受管试点不开放传统模式的插件和工具审批入口。实际可用功能还受成员权限和终端同步状态约束。

- **受管模式**需要在组织的 `feature_flags_json` 中启用 `managedWork.knowledgeChat`。模板和技能另由 `managedWork.templates`、`managedWork.skills` 控制。还需完成[推理与留存配置](#推理与留存配置)。
- **传统模式**适用于未设置 `managedWork` 的组织。工具审批由顶层 `toolPermissions` 控制，省略时默认启用。已设置 `managedWork` 但关闭知识问答时，不会回退到传统模式。

获准试点的组织可参考以下 `feature_flags_json` 片段。请保留组织的其他配置项，开关使用 JSON 布尔值。仅启用开关不会授予成员资料访问权。

```json
{
  "managedWork": {
    "knowledgeChat": true,
    "templates": true,
    "skills": true
  }
}
```

## 更多截图

下列 16 张图按使用场景分组。展开后可点击图片查看大图。

<details>
<summary><strong>员工工作区、知识目录与个人用量</strong> · 3 张</summary>

**新建任务时选择知识范围、模板或技能**

![新建任务时选择知识范围、模板或技能](./docs/images/client-home.png)

**差旅制度库中的三份文档，可带入单份文件或整个库**

![差旅制度库中的三份文档，可带入单份文件或整个库](./docs/images/client-knowledge.png)

**员工查看个人用量、费用趋势和提额入口**

![员工查看个人用量、费用趋势和提额入口](./docs/images/client-usage.png)

</details>

<details>
<summary><strong>文档分段、检索测试、成员权限与受管资源</strong> · 4 张</summary>

**查看住宿费管理办法的文档版本、解析状态和分段原文**

![查看住宿费管理办法的文档版本、解析状态和分段原文](./docs/images/admin-knowledge-chunks.png)

**用住宿费、行程和凭证测试检索，检查命中段落**

![用住宿费、行程和凭证测试检索，检查命中段落](./docs/images/admin-knowledge-search.png)

**查看每位成员的授权来源、实际访问范围和同步情况**

![查看每位成员的授权来源、实际访问范围和同步情况](./docs/images/admin-knowledge-access.png)

**受管资源中心列出企业指令、员工模板和无脚本技能**

![受管资源中心列出企业指令、员工模板和无脚本技能](./docs/images/admin-resources.png)

</details>

<details>
<summary><strong>个人资料库、企业插件与工具审批</strong> · 4 张</summary>

**员工打开资料库中的客户访谈整理插件，查看包含的访谈摘要技能**

![员工打开资料库中的客户访谈整理插件，查看包含的访谈摘要技能](./docs/images/client-library.png)

**管理员查看已发布的企业插件及授权管理入口**

![管理员查看已发布的企业插件及授权管理入口](./docs/images/admin-plugins.png)

**员工在会话中查看导出访谈纪要和发送交付邮件两项待审批申请**

![员工在会话中查看导出访谈纪要和发送交付邮件两项待审批申请](./docs/images/client-tool-approval.png)

**管理员查看工具申请理由、待审批事项和历史决定**

![管理员查看工具申请理由、待审批事项和历史决定](./docs/images/admin-tool-approvals.png)

</details>

<details>
<summary><strong>管理端登录、网关、费用核对与终端设备</strong> · 5 张</summary>

**管理端登录页的账号、密码和验证码输入框**

![管理端登录页的账号、密码和验证码输入框](./docs/images/admin-login.png)

**AI 网关总览汇总用量、模型、成员与待办事项**

![AI 网关总览汇总用量、模型、成员与待办事项](./docs/images/admin-dashboard.png)

**查看组织上游服务、协议、凭据状态和模型目录**

![查看组织上游服务、协议、凭据状态和模型目录](./docs/images/admin-gateway.png)

**调用详情展示运行编号、用途、待核实状态和预占费用**

![调用详情展示运行编号、用途、待核实状态和预占费用](./docs/images/admin-cost-review.png)

**终端台账展示在线状态、系统版本和组织远程访问上限**

![终端台账展示在线状态、系统版本和组织远程访问上限](./docs/images/admin-devices.png)

</details>

## 系统架构

```mermaid
flowchart LR
    C["员工工作区 · Electron / Web"] -->|"/v1 · 登录、知识与审批"| S["sa-admin · Spring Boot"]
    A["管理端 · Vue"] -->|"/admin/openwork"| S
    S --> D["openwork-den"]
    S --> G["openwork-gateway"]
    D -->|"授权推理"| G
    C <-->|"/v1/relay/ws"| D
    D --> P[("PostgreSQL 17")]
    D --> R[("Redis")]
    G --> P
    G --> R
    G --> M["获准使用的模型服务"]
```

| 目录 | 职责与技术栈 |
| --- | --- |
| [client](./client/) | React、TypeScript、Electron、Web 界面与本地 `openwork-server`。 |
| [admin-web](./admin-web/) | Vue 3、Ant Design Vue、ECharts。管理组织、知识、模型、用量、设备和审计。 |
| [backend/sa-admin](./backend/sa-admin/) | Spring Boot 3.5 运行入口与管理接口。[sa-base](./backend/sa-base/) 和 [openwork-common](./backend/openwork-common/) 提供公共能力。 |
| [backend/openwork-den](./backend/openwork-den/) | 组织认证、桌面策略、知识与资源授权、插件、工具审批、设备和 WebSocket 反向中继。 |
| [backend/openwork-gateway](./backend/openwork-gateway/) | `/api/v1` 模型代理、权限校验、路由、配额和计量。 |
| [sql/postgresql](./sql/postgresql/) · [deploy](./deploy/) | 四个 schema 的版本脚本、首装 SQL、Docker Compose 和 HTTPS 入口。 |

## 快速开始

以下步骤用于**新的本地开发实例**。准备 JDK 17 或 21、Maven 3.9+、Docker Compose v2、Node.js `>=24.22.1 <25`、员工端 pnpm 11.4.0、管理端 pnpm 10.33.2 与 Bun。桌面构建和员工端契约测试需要 Bun。本地编排提供 PostgreSQL 17、pgvector、pg_trgm 和 Redis 7。

### 1. 准备配置

```bash
git clone https://github.com/zhanghao8686/haoz-work.git
cd haoz-work
cp -n .env.example .env
chmod 600 .env
```

编辑 [环境变量模板](./.env.example) 的本地副本 `.env`，不要提交密钥。除克隆外，以下命令都从 `haoz-work` 根目录运行。

- 保留默认数据库角色 `openwork_migrator` 和 `openwork_app`。分别设置 `PG_SUPERUSER_PASSWORD`、`DB_MIGRATOR_PASSWORD`、`DB_PASSWORD`。选择空闲的 `DB_PORT` 和 `REDIS_PORT`。本地 Redis 只绑定回环地址，`REDIS_PASSWORD` 留空。
- 预先创建权限为 `0700` 的私有目录，将绝对路径写入 `OPENWORK_KB_STORAGEDIR`。为下列三个变量分别运行一次生成命令，将三把密钥分开保管。
- 首装时填写 `ADMIN_INIT_USERNAME`、`ADMIN_INIT_PASSWORD` 和四项 `OPENWORK_BOOTSTRAP_*`，分别创建后台管理员与组织负责人。确认能登录后移除引导密码。按需设置 `KNIFE4J_PASSWORD`。

`OPENWORK_CRYPTO_MASTER_KEY_V1` · `OPENWORK_CRYPTO_TURN_KEY_V1` · `OPENWORK_CRYPTO_DIGEST_KEY_V1`

```bash
openssl rand -base64 32
```

### 2. 首次初始化并启动后端

仅对全新本地数据库执行一次。下面的 Bash 命令会读取 `.env`，只加载自己审核过、符合 Shell 语法的文件，含空格的值请加引号。确认初始化脚本报告四个 schema 与运行账号权限均通过后再继续。

```bash
docker compose -p haoz-dev --env-file .env -f deploy/docker-compose.yml up -d --wait
set -a
source ./.env
set +a
PG_CONTAINER=haoz-work-postgres scripts/init-local-db.sh
unset PG_SUPERUSER_PASSWORD DB_MIGRATOR_PASSWORD
```

在同一终端运行后端。以后重启时仅需重新加载运行配置并启动服务，不要重放初始化脚本。

```bash
mvn -f backend/pom.xml -DskipTests package
java -jar backend/sa-admin/target/sa-admin-dev-1.0.0-SNAPSHOT.jar
```

默认后端地址为 `http://127.0.0.1:1024`，开发环境接口文档路径为 `/doc.html`。

### 3. 启动管理端

另开一个终端运行以下命令。访问 `http://localhost:8081`，用后台管理员登录，选择组织，在「上游模型与目录」接入服务商并发布模型，给测试成员分配权限。

```bash
pnpm --dir admin-web install --frozen-lockfile --strict-peer-dependencies
pnpm --dir admin-web run dev
```

### 4. 启动员工端

另开一个终端安装客户端依赖并启动 Electron。桌面开发脚本会按需启动 Vite。使用组织负责人或受邀员工账号登录，选择工作区。

```bash
pnpm --dir client install --frozen-lockfile
OPENWORK_DEN_BASE_URL=http://127.0.0.1:1024 pnpm --dir client/apps/desktop run dev
```

仅预览 Web 界面时，安装客户端依赖后可单独运行以下命令。默认端口为 `5173`。Web 界面需要连接工作区服务才能创建完整会话。开发环境未注册 `openwork://` 时，可在认证页复制一次性登录码并在客户端粘贴，切勿分享登录码。

```bash
pnpm --dir client/apps/app run dev:web
```

## 生产部署

### 新环境首装

[生产编排](./deploy/docker-compose.prod.yml) 适用于独立的新环境。使用单独的环境文件、项目名和数据卷。旧的 `OPENWORK_DB_*`、`OPENWORK_REDIS_*`、`OPENWORK_PG_*` 和 `OPENWORK_ADMIN_INIT_*` 变量需按 [当前模板](./.env.example) 重新映射。设置 Redis 密码，将 `HAOZ_TLS_DIR` 指向包含 `fullchain.pem` 和 `privkey.pem` 的目录，将 `HAOZ_POLICY_DIR` 指向受控的只读策略目录。

在独立部署目录准备好生产 `.env`。先用临时容器检查空卷初始化，确认通过后再启动正式编排。

```bash
node scripts/check-production-deployment.mjs --integration
docker compose -p haoz-prod --env-file .env -f deploy/docker-compose.prod.yml up -d --build --wait
```

只对外开放 HTTPS。核对 `/admin/`、`/api/login/getCaptcha`、`/admin/openwork/` 下的授权接口和 `/login`。另行验证真实回跳、换码、文件上传及 `/v1/kb/ask` 流式响应。完成首装后核对负责人并撤下引导密码。

### 邮件验证码（可选）

生产环境默认关闭，申请或校验返回 HTTP 503。启用前在独立环境文件中填写 `MAIL_HOST`、`MAIL_PORT`（默认 465）、`MAIL_USERNAME`（发件邮箱）和 `MAIL_PASSWORD`，再将 `OPENWORK_AUTH_OTP_ENABLED` 设为 `true` 并重建后端。默认使用隐式 TLS，须能验证证书及主机名。开发环境未开启投递时仅模拟验证码。

使用有效员工的测试邮箱实际收件。每个邮箱 60 秒内受理一次申请，登录码有效期 5 分钟，连续输错 5 次后失效。邮件服务拒绝投递时返回 503。未注册邮箱与已受理申请使用相同提示，避免暴露员工名单。受理成功不能证明到达收件箱。上线前另行验收退信处理、出口限流和员工侧登录流程。

### 企业单点登录（可选）

1. 先确认管理员有权管理该邮箱域。生产环境在只读策略目录的 `application-prod.yaml` 中设置 `openwork.sso.public-origin`，例如 `https://work.example.org`。只填外部 HTTPS 源地址，不能包含路径、参数或凭据。开发环境仅允许本机回环地址使用 HTTP。
2. 在后台配置 OIDC 提供商，首次联调先关闭「强制走 SSO」。将 `/v1/auth/sso/oidc/{providerId}/callback` 拼到公开地址后，作为完整回调地址登记到身份源。配置 ID 取保存结果的 `data.id` 或域名发现结果的 `providerId`。使用与签发者完全一致的 Issuer。更换身份源、客户端或换码地址时须重新填写原先已配置的密钥。
3. 默认用 JWKS 和 RS256。身份源需支持授权码、PKCE S256、nonce 和单一客户端受众，返回 `sub`、`iat`、`exp`、`email` 及布尔值 `email_verified=true`。有客户端密钥时按表单方式换码。明确注册 HS256 的客户端可通过管理 API 指定 `extraConfig.id_token_signed_response_alg` 为 `HS256`，使用独立的高熵密钥，至少 32 字节。不能依据令牌自动切换算法。
4. 员工在原标签页输入工作邮箱，点「企业单点登录」。新邮箱会占用一个普通成员席位。已有账号必须是本组织有效成员，同邮箱不会自动加入第二个组织。确认登录、回跳、退出、停用和恢复路径后再开启强制登录。开启后该域的新密码和验证码登录都会被拒绝。存量会话如需撤销，请另外强制下线。

当前成员仍以邮箱关联。启用前须核实域名、身份源管理权限和邮箱回收规则。多组织共享身份、邮箱重新分配和具体厂商的兼容性须单独验证。SAML 仅预留配置。

### 推理与留存配置

企业问答默认关闭。按组织启用后，在策略目录的 `application-prod.yaml` 中配置 `openwork.kb.retention.days[组织ID]` 与 `openwork.kb.inference.rules`。规则需明确组织、库、数据级别、用途、供应商、模型和目标地址。只向获准的目标发送资料。上线前用有权和无权的成员分别验证检索、提问、回看及撤权后的访问结果。

### 升级、备份与终端兼容性

- [首装 SQL](./deploy/bootstrap-postgres.sql) 仅用于 PG17 空卷，运行账号不执行 DDL。失败时隔离故障卷。不要直接挂载 PG16 旧卷或删除原卷。存量实例须单独安排停写、备份、分域增量迁移和恢复演练。
- 后端保持单写入。将数据库、`/app/kb-files` 和定位清单配套备份，密钥单独保存。回滚版本也必须执行当前授权校验。
- 员工登录后，服务端先检查组织是否开通知识问答。未开通时返回 HTTP 403。已开通时，提问或回看缺少 `X-Work-Contract: managed-v1` 会返回 HTTP 426。双方支持 `managed-v1` 后仍须校验授权和清单回执。新客户端遇到不兼容的清单时停止应用，不沿用旧授权或回退到个人模型。
- 桌面交付采用 [Haoz 打包配置](./client/apps/desktop/electron-builder.haoz.yml)。它与 `electron-builder.enterprise.yml` 的应用标识不同，不可直接互作升级包。上一受支持版本仍待核定。仅使用企业核准的签名包，禁用公共更新源，`0.0.0-dev` 仅供开发。
- 试点时记录域名、证书、系统及架构、版本、包来源和签名结果。在真实终端验证登录回跳、重启后的配置保留、安装升级及卸载后的本地数据处置。本文的 Web 截图不代表桌面发行验收。

## 验收

安装两端依赖后，检查客户端许可边界、生产配置、员工端全仓检查和两端构建。安装 Helm 后，员工端检查还会验证 Helm Chart 能否渲染。

```bash
node client/scripts/check-mit-compliance.mjs
node scripts/check-production-deployment.mjs
pnpm --dir client run check
pnpm --dir client run build:web
pnpm --dir admin-web test
pnpm --dir admin-web run typecheck
pnpm --dir admin-web run build:prod
```

后端回归需要 Bash、Docker、OpenSSL、Python 3.9+、JDK 和 Maven。在本机 Docker 中运行[隔离测试脚本](./scripts/test-backend-isolated.sh)，无需准备 `.env` 或已有测试库。脚本为本轮创建 PG17 和 Redis，端口仅绑定回环地址，初始化四个 schema，跑完测试回收临时容器和知识目录。模块报告保留在各自的 `target/surefire-reports/`，分享前请脱敏。依赖已缓存时可以加 `--offline`。

```bash
scripts/test-backend-isolated.sh
python3 scripts/check-maven-licenses.py
```

建议用同一组演示数据复核三件事。授权员工能从答案返回原文，未授权或撤权成员不能读取相同内容，管理员可以用运行编号核对计量记录。传统模式下另验工具的单次允许、驳回及申请人状态。

### 本地发布检查

准备 Gitleaks 8.24.3 或兼容版本，确认本地 `origin/main` 已与远端对齐。完成两端 Web 构建后，在干净工作区打生产包并验收。

```bash
mvn -f backend/pom.xml -Pprod -DskipTests package
node scripts/check-release.mjs --base origin/main --admin admin-web/dist --client client/apps/app/dist --jar backend/sa-admin/target/sa-admin-prod-*.jar
```

检查覆盖未推送提交的完整区间、双语截图、工作区边界、打包过滤规则和[随附声明](./THIRD_PARTY_NOTICES.md)。单独验收已暂存的一批修改时可增加 `--staged`，提交后再按新版本复跑。脚本只读本地 Git，不联系或推送 GitHub。后端全量测试、生产部署验证和桌面签名验收仍需独立执行。

## 路线图

- **受管试点**已包含知识问答、引用溯源、模板、无脚本技能、同步回执和费用核对。实际开放范围取决于组织配置。
- **继续验证**智能问数与知识图谱已有部分实现，尚未对上述受管办公流程开放。桌面签名、跨版本升级与恢复仍需按终端验收。
- **后续方向**包括跨设备记忆、敏感信息防护、更多办公系统集成和模型评测。这里未承诺发行版本或日期。

## 许可与致谢

本项目采用 [MIT 许可](./LICENSE)。客户端源自 [OpenWork](https://github.com/different-ai/openwork) 的 MIT 部分，保留 [客户端许可](./client/LICENSE)，不包含上游 `ee/`。Java 后端和管理端基于 [SmartAdmin](https://github.com/1024-lab/smart-admin)。上游版本和版权声明见根许可证。

发行时保留许可证和实际依赖的第三方声明，包括 Apache Commons CSV 1.11.0（Apache-2.0）与 eventsource-parser 3.1.1（MIT）。对扫描未识别许可的依赖逐项复核。
