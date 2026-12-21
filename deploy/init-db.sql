-- 仅用于 PG17 专用空实例。已有账号或业务域时中止，禁止在此重置旧库密码。
\set ON_ERROR_STOP on
\if :{?migrator_password}
\else
  \getenv migrator_password DB_MIGRATOR_PASSWORD
\endif
\if :{?app_password}
\else
  \getenv app_password DB_PASSWORD
\endif
SELECT current_database() AS db_name \gset
SELECT length(:'app_password') > 0 AND length(:'migrator_password') > 0
   AND :'app_password' <> :'migrator_password' AS separate_passwords \gset
\if :separate_passwords
\else
  DO $$ BEGIN RAISE EXCEPTION '请为迁移和运行账号设置不同的非空密码'; END $$;
\endif
BEGIN;
DO $$
BEGIN
    IF current_setting('server_version_num')::integer / 10000 <> 17 THEN
        RAISE EXCEPTION '仅支持 PostgreSQL 17 空库初始化';
    END IF;
    IF EXISTS (SELECT FROM pg_roles WHERE rolname IN ('openwork_migrator','openwork_app'))
       OR EXISTS (SELECT FROM pg_namespace WHERE nspname IN ('smart_admin','den','gateway','knowledge')) THEN
        RAISE EXCEPTION '已存在业务账号或业务域，请核对版本后走升级流程';
    END IF;
END $$;

CREATE ROLE openwork_migrator LOGIN PASSWORD :'migrator_password';
CREATE ROLE openwork_app LOGIN PASSWORD :'app_password';
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE CREATE, TEMPORARY ON DATABASE :"db_name" FROM PUBLIC;
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;
CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;

CREATE SCHEMA smart_admin AUTHORIZATION openwork_migrator;
CREATE SCHEMA den AUTHORIZATION openwork_migrator;
CREATE SCHEMA gateway AUTHORIZATION openwork_migrator;
CREATE SCHEMA knowledge AUTHORIZATION openwork_migrator;
COMMENT ON SCHEMA smart_admin IS 'SmartAdmin 后台核心管理';
COMMENT ON SCHEMA den IS '企业控制面、授权和会话';
COMMENT ON SCHEMA gateway IS '模型网关与计量';
COMMENT ON SCHEMA knowledge IS '企业知识库、文档、检索及指标';

GRANT CONNECT ON DATABASE :"db_name" TO openwork_migrator, openwork_app;
GRANT USAGE ON SCHEMA smart_admin, den, gateway, knowledge TO openwork_app;
ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA smart_admin, den, gateway, knowledge
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO openwork_app;
ALTER DEFAULT PRIVILEGES FOR ROLE openwork_migrator IN SCHEMA smart_admin, den, gateway, knowledge
    GRANT USAGE, SELECT ON SEQUENCES TO openwork_app;
-- 扩展在 public，业务账号仅有 USAGE。
ALTER ROLE openwork_app IN DATABASE :"db_name" SET search_path = smart_admin, den, gateway, knowledge, public;
ALTER ROLE openwork_migrator IN DATABASE :"db_name" SET search_path = smart_admin, den, gateway, knowledge, public;
COMMIT;
