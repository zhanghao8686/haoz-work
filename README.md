# haoz-work

企业级 AI 协同工作台（商用合规单仓）：基于纯 MIT 客户端壳 + 自研 Java 17 企业控制面（多租户/身份/桌面策略/受管资源）与 AI 模型网关计量。

## 目录结构

| 目录 | 说明 | 技术栈 / 包名 |
|---|---|---|
| `backend/` | 企业级 Java 后端（`openwork-parent`，`groupId: com.haoz.openwork`） | Java 17 · Spring Boot 3.5.4 · MyBatis-Plus 3.5.12 · PostgreSQL 17 · Redis |
| `admin-web/` | 企业管理后台前端（组织、策略、模型目录、额度与账单报表） | Vue 3 · TypeScript · Vite · Ant Design Vue 4 |
| `client/` | 纯 MIT 客户端（Web UI + Electron 桌面壳 + 本地 Server；已物理移除 `ee/`） | TypeScript · pnpm workspace |
| `sql/` | PostgreSQL 17 Flyway 迁移脚本（`smart_admin/`、`den/`、`gateway/`） | PostgreSQL 17 |
| `deploy/` | 本地与生产 Docker Compose 编排配置 | Docker Compose |

## 开源合规基线

- `backend/` 管理底座与 `admin-web/` 源自 `lab1024/smart-admin@1bfb879a`（MIT）。
- `client/` 源自 `different-ai/openwork@07ef05a5` 纯 MIT 部分，已物理移除 `ee/` 与 `LicenseRef-OpenWork-EE.txt`，可通过 `node client/scripts/check-mit-compliance.mjs` 验证零 EE 引用。
- 新增企业控制面与 AI 网关模块（`com.haoz.openwork.*`）遵循洁净室原则独立设计与实现。

## 环境变量配置

复制 `.env.example` 为 `.env`（不入 Git）并填入本地 PostgreSQL / Redis 与主加密密钥配置。

## 常用验证命令

```bash
# 1. MIT 合规门禁检查
node client/scripts/check-mit-compliance.mjs

# 2. Java 后端编译与测试
mvn -f backend/pom.xml test-compile
```
