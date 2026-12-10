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
- **单写与零跨域外键**：每张表只由所属模块写入；**严禁在 `gateway` 与 `den` 或 `smart_admin` 之间建立跨 schema 数据库外键**，跨模块仅保存稳定业务 ID；数据库层不加业务枚举类 `CHECK` 约束，统一由 Java 枚举与参数校验控制。
- **MIT 合规与洁净室**：`client/` 严禁出现 `ee/` 目录或 `@openwork-ee/*` 引用；每次发版前运行 `node client/scripts/check-mit-compliance.mjs`；所有后端契约仅以 MIT 侧客户端代码为依据，禁止复制或直译 OpenWork `ee/` 源码。
- **凭据安全**：严禁在 yaml/源码中硬编码明文密码或密钥，统一通过环境变量读取；第三方 API Key/Secret 使用 AES-256-GCM 加密存储，网关密钥（`ow_gw_*`）与会话 Token 仅存前缀与 SHA-256 哈希。

## 3. 代码风格、注释与审计字段约定（对齐 `sa-admin`）

为保持整个 `backend/` 代码风格一致，所有新增模块（`openwork-common`、`openwork-den`、`openwork-gateway`）统一遵循以下来自 `sa-admin` 的源码习惯：

- **通用审计字段**：
  - 时间字段统一命名为 **`create_time`**、**`update_time`**（Java `LocalDateTime`，配 `@TableField(fill = ...)`），直接复用 `sa-base` 的 `MybatisPlusFillHandler` 自动填充；
  - 布尔/开关/逻辑删除字段统一 **`*_flag`** 后缀（如 `deleted_flag`、`disabled_flag`、`enabled_flag`、`active_flag`），库里用 `smallint NOT NULL DEFAULT 0/1`，Java 实体映射为 `Boolean`；
  - 备注统一 `remark`，按需增加 `create_user_id` / `update_user_id`（不强制继承无用的通用 `BaseEntity`）。
- **分层与命名习惯**：
  - 实体用 `@Data` + `@TableName("...")`；Dao 放 `dao/*Dao.java`（`@Mapper`），XML 放 `resources/mapper/<模块>/*Mapper.xml`；
  - 对象拷贝复用 `SmartBeanUtil.copy/copyList`，分页复用 `SmartPageUtil`，业务枚举放 `constant/` 并实现 `BaseEnum`。
- **注释习惯**：
  - 类头写简洁中文业务职责 + `@author` + `@date`（新代码使用自有署名，不带原脚手架版权头）；
  - Entity / Form / VO 每个字段上方使用 `/** 中文注释 */` 多行 JavaDoc；Controller 方法统一加 `@Operation(summary = "...")`。

## 4. 常用命令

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
