-- haoz_work 数据库 Schema 与最小权限角色初始化脚本
-- 说明：请在目标数据库 haoz_work 上由超级用户执行，密码通过 psql -v 传入：
--   psql -d haoz_work -v migrator_password='...' -v app_password='...' -f deploy/init-db.sql

-- 1. 创建迁移账号（负责 Flyway DDL）与运行账号（仅具备 DML 权限）
SELECT format('CREATE ROLE openwork_migrator LOGIN PASSWORD %L', :'migrator_password')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'openwork_migrator')\gexec

SELECT format('ALTER ROLE openwork_migrator WITH LOGIN PASSWORD %L', :'migrator_password')\gexec

SELECT format('CREATE ROLE openwork_app LOGIN PASSWORD %L', :'app_password')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'openwork_app')\gexec

SELECT format('ALTER ROLE openwork_app WITH LOGIN PASSWORD %L', :'app_password')\gexec

-- 2. 收紧 public schema 建表权限
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE CREATE ON SCHEMA public FROM openwork_app;

-- 3. 创建三个业务 Schema，所有者归属 openwork_migrator
CREATE SCHEMA IF NOT EXISTS smart_admin AUTHORIZATION openwork_migrator;
CREATE SCHEMA IF NOT EXISTS den AUTHORIZATION openwork_migrator;
CREATE SCHEMA IF NOT EXISTS gateway AUTHORIZATION openwork_migrator;

COMMENT ON SCHEMA smart_admin IS 'SmartAdmin 后台核心管理 Schema';
COMMENT ON SCHEMA den IS 'OpenWork 企业控制面（多租户、身份、策略、受管资源）Schema';
COMMENT ON SCHEMA gateway IS 'OpenWork AI 模型网关与 Token 计量 Schema';

-- 4. 授予连接与 Schema 使用权限
GRANT CONNECT ON DATABASE haoz_work TO openwork_migrator, openwork_app;
GRANT USAGE, CREATE ON SCHEMA smart_admin, den, gateway TO openwork_migrator;
GRANT USAGE ON SCHEMA smart_admin, den, gateway TO openwork_app;

-- 5. 对已存在及未来由 openwork_migrator 创建的表/序列，自动授予 openwork_app 最小 DML 权限
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA smart_admin, den, gateway TO openwork_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA smart_admin, den, gateway TO openwork_app;

ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA smart_admin
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO openwork_app;
ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA smart_admin
    GRANT USAGE, SELECT ON SEQUENCES TO openwork_app;

ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA den
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO openwork_app;
ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA den
    GRANT USAGE, SELECT ON SEQUENCES TO openwork_app;

ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA gateway
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO openwork_app;
ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA gateway
    GRANT USAGE, SELECT ON SEQUENCES TO openwork_app;

-- 6. 设置运行账号默认搜索路径（禁止落入 public）
ALTER ROLE openwork_app IN DATABASE haoz_work SET search_path = smart_admin, den, gateway;
ALTER ROLE openwork_migrator IN DATABASE haoz_work SET search_path = smart_admin, den, gateway;
