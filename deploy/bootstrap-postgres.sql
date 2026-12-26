-- 只供空实例首装。存量库禁止重放此清单，改用各域已核定的增量版本。
\set ON_ERROR_STOP on
\i /bootstrap/init-db.sql
SET ROLE openwork_migrator;
SET search_path = smart_admin, public;
\i /bootstrap/migrations/smart_admin/V1__smart_admin_core.sql
\i /bootstrap/migrations/smart_admin/V2__openwork_admin_menus.sql
\i /bootstrap/migrations/smart_admin/V3__smart_admin_support_tables.sql
\i /bootstrap/migrations/smart_admin/V4__smart_admin_system_menus.sql
\i /bootstrap/migrations/smart_admin/V5__openwork_full_parity_menus.sql
\i /bootstrap/migrations/smart_admin/V6__openwork_device_menus.sql
\i /bootstrap/migrations/smart_admin/V7__openwork_kb_menus_and_serial.sql
\i /bootstrap/migrations/smart_admin/V8__employee_bound_org_id.sql
\i /bootstrap/migrations/smart_admin/V9__grant_super_admin_openwork_menus.sql
SET search_path = den, public;
\i /bootstrap/migrations/den/V1__den_core.sql
\i /bootstrap/migrations/den/V2__den_full_parity.sql
\i /bootstrap/migrations/den/V3__den_remote_devices.sql
\i /bootstrap/migrations/den/V4__managed_receipts_and_turns.sql
\i /bootstrap/migrations/den/V5__managed_resource_access.sql
SET search_path = gateway, public;
\i /bootstrap/migrations/gateway/V1__gateway_core.sql
\i /bootstrap/migrations/gateway/V2__gateway_full_parity.sql
-- V3 的并发索引不能包入事务。
\i /bootstrap/migrations/gateway/V3__managed_usage_attempts.sql
RESET ROLE;

-- 知识域 V1 显式建 schema，仅在此事务中临时授予 CREATE。
BEGIN;
GRANT CREATE ON DATABASE :"db_name" TO openwork_migrator;
SET LOCAL ROLE openwork_migrator;
SET LOCAL search_path = knowledge, public;
\i /bootstrap/migrations/knowledge/V1__knowledge_core.sql
RESET ROLE;
REVOKE CREATE ON DATABASE :"db_name" FROM openwork_migrator;
COMMIT;
SET ROLE openwork_migrator;
SET search_path = knowledge, public;
\i /bootstrap/migrations/knowledge/V2__kb_bi_maturity_v21.sql
\i /bootstrap/migrations/knowledge/V3__kb_bi_maturity_v22.sql
\i /bootstrap/migrations/knowledge/V4__knowledge_revision.sql
RESET ROLE;
