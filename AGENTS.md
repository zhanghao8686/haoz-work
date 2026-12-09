# haoz-work 仓库开发规范

本仓库为统一单仓（Monorepo），整合企业级 Java 后端（`backend/`）、企业管理后台前端（`admin-web/`）、纯 MIT 客户端（`client/`）与 PostgreSQL 17 脚本（`sql/`）。

通用工作流与工程基准见父工作台 `AGENTS.md` 与 `.agents/guidance/`；Spec 档案位于 `../../.spec-workflow/projects/haoz-work/`。

## 1. 模块划分与协议隔离红线

`backend/` 的 Maven 父坐标为 `com.haoz.openwork:openwork-parent`，不同模块的协议与风格**严格隔离，严禁混用**：

| 维度 | `sa-admin`（企业管理后台，沿用 SmartAdmin） | `openwork-common` / `openwork-den` / `openwork-gateway`（新增模块） |
|---|---|---|
| **Java 根包名** | `net.lab1024.sa.*`（存量 562 文件保持不动） | `com.haoz.openwork.{common,den,gateway}.*` |
| **路由前缀** | SmartAdmin 管理端接口 | `den`：`/v1/**`；`gateway`：`/api/v1/**` |
| **响应体与状态码** | 沿用 `ResponseDTO<T>`（HTTP 200 + 数字业务码） | **严禁使用 `ResponseDTO`**；严格返回真实 HTTP 状态码（401/403/404/429）与 MIT 客户端 / OpenAI / Anthropic 约定 JSON |
| **鉴权方式** | Sa-Token + `@SaCheckPermission` 员工体系 | 独立拦截器：`den` 校验 Bearer Session Token，`gateway` 校验 `ow_gw_*` 密钥哈希 |
| **REST 与 Service** | 兼容存量习惯，复用 `SmartBeanUtil`、`PageParam`、`PageResult` | 必须使用标准 REST 动词（禁止 `GET` 删除）；Service 返回业务对象或抛业务异常，构造器注入（`@RequiredArgsConstructor`） |
| **Spring 扫描隔离** | 不得扫描或拦截 `com.haoz.openwork.*` 的 Controller 与路由 | 各自显式限定包扫描路径与独立 `GlobalExceptionHandler` |

## 2. 数据库与合规红线

- 全新 PostgreSQL 17 数据库，划分 `smart_admin`、`den`、`gateway` 三个 schema，Flyway 脚本放 `sql/postgresql/<schema>/`。
- **单写与零跨域外键**：每张表只由所属模块写入；**严禁在 `gateway` 与 `den` 或 `smart_admin` 之间建立跨 schema 数据库外键**，跨模块仅保存稳定业务 ID。
- **MIT 合规与洁净室**：`client/` 严禁出现 `ee/` 目录或 `@openwork-ee/*` 引用；每次发版前运行 `node client/scripts/check-mit-compliance.mjs`；所有后端契约仅以 MIT 侧客户端代码为依据，禁止复制或直译 OpenWork `ee/` 源码。
- **凭据安全**：严禁在 yaml/源码中硬编码明文密码或密钥，统一通过环境变量读取；第三方 API Key/Secret 使用 AES-256-GCM 加密存储，网关密钥（`ow_gw_*`）与会话 Token 仅存前缀与 SHA-256 哈希。

## 3. 常用命令

```bash
# MIT 合规检查
node client/scripts/check-mit-compliance.mjs

# 后端编译与单测
mvn -f backend/pom.xml test-compile
mvn -f backend/pom.xml -pl sa-admin -am test

# 管理端前端（独立 package.json，不与 client/ 混用 workspace）
pnpm --dir admin-web install
pnpm --dir admin-web dev
```
