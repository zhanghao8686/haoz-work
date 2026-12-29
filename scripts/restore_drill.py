"""只对本次生成的合成样本做冷备恢复演练。不接受外部连接或用户备份。"""
import hashlib
import hmac
import json
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
from contextlib import contextmanager
from pathlib import Path

from production_smoke import ROOT, environment

IMAGE = "pgvector/pgvector:0.8.6-pg17"


def keys():
    """模拟独立托管的三个密钥版本，仅在本进程内存中存在。"""
    return {name + "-v1": secrets.token_bytes(32) for name in ("master", "turn", "digest")}


def checkpoint(directory, rows, versions):
    """用文件列表、数据库摘要和随机演练密钥的校验值确定同一个备份时点。"""
    files = {}
    for path in sorted(directory.rglob("*")):
        if path.is_symlink():
            raise ValueError("私有卷内不接受软链")
        if path.is_file():
            files[path.relative_to(directory).as_posix()] = hashlib.sha256(path.read_bytes()).hexdigest()
    bundle = hashlib.sha256(rows + json.dumps(files, sort_keys=True).encode()).digest()
    return bundle, {name: hmac.digest(key, bundle, "sha256") for name, key in versions.items()}


def check_restored(expected, directory, rows, versions):
    """核对独立副本，错误中不回显私有元数据。"""
    if checkpoint(directory, rows, versions) != expected:
        raise ValueError("恢复副本与备份点不一致，禁止开放")


def docker(*args, data=None, env=None):
    """通过标准输入传递归档，仅返回命令结果，避免输出库内容。"""
    return subprocess.run(["docker", *args], input=data, capture_output=True,
                          env=env, timeout=150, check=True).stdout


@contextmanager
def instance(tmp, source=False):
    """目标库完全不挂载首装文件。两端都不暴露端口，也不接入外部网络。"""
    env = environment(tmp)
    env["POSTGRES_PASSWORD"] = env["PG_SUPERUSER_PASSWORD"]
    options = []
    if source:
        options = ["-e", "POSTGRES_DB=drill", "-e", "DB_MIGRATOR_PASSWORD", "-e", "DB_PASSWORD",
                   "-v", f"{ROOT}/deploy/init-db.sql:/bootstrap/init-db.sql:ro",
                   "-v", f"{ROOT}/sql/postgresql:/bootstrap/migrations:ro",
                   "-v", f"{ROOT}/deploy/bootstrap-postgres.sql:/docker-entrypoint-initdb.d/init.sql:ro"]
    cid = docker("run", "--rm", "-d", "--network", "none", "-e", "POSTGRES_PASSWORD",
                 *options, IMAGE, env=env).decode().strip()
    try:
        for _ in range(90):
            try:
                docker("exec", cid, "pg_isready", "-q", "-h", "127.0.0.1", "-U", "postgres")
                break
            except subprocess.CalledProcessError:
                time.sleep(1)
        else:
            raise RuntimeError("PG17 启动超时")
        yield cid
    finally:
        docker("stop", "-t", "3", cid)


def sql(cid, statement, db="drill"):
    """仅在本次临时容器内部使用本地套接字运行 SQL。"""
    return docker("exec", "-i", cid, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                  "-U", "postgres", "-d", db, data=statement.encode())


def snapshot(cid):
    """按表排序后对合成小样本进行整行核对，含表权限、发号位置及运行角色配置。"""
    return sql(cid, r"""
        BEGIN READ ONLY;
        SET TIME ZONE 'UTC';
        SELECT format('SELECT %L, count(*), encode(sha256(convert_to(coalesce(
          string_agg(to_jsonb(t)::text, chr(10) ORDER BY to_jsonb(t)::text COLLATE "C"), ''''), ''UTF8'')), ''hex''),
          has_table_privilege(''openwork_app'', %L, ''SELECT''),
          has_table_privilege(''openwork_app'', %L, ''TRUNCATE'') FROM %I.%I t',
          schemaname||'.'||tablename, schemaname||'.'||tablename, schemaname||'.'||tablename, schemaname, tablename)
        FROM pg_tables WHERE schemaname IN ('smart_admin','den','gateway','knowledge') ORDER BY 1
        \gexec
        SELECT 'seq', schemaname, sequencename, last_value FROM pg_sequences
        WHERE schemaname IN ('smart_admin','den','gateway','knowledge') ORDER BY 2,3;
        SELECT 'access', has_database_privilege('openwork_app',current_database(),'CREATE'),
               has_database_privilege('openwork_app',current_database(),'TEMP');
        SET LOCAL ROLE openwork_app;
        SELECT count(*) FROM knowledge.kb_document;
        COMMIT;
    """)


def seed(cid, source):
    """增加一份带原件与清单的合成资料、一项定向授权和一笔待核实用量。"""
    key = "org_trial/1/kbf_" + "a" * 26 + ".txt"
    original = source / "kb-files" / key
    original.parent.mkdir(parents=True)
    text = b"sample policy"
    original.write_bytes(text)
    digest = hashlib.sha256(text).hexdigest()
    manifest = {"parserVersion": "kb-1", "fileSha256": digest, "blocks": [
        {"locator": "sample", "normalizedTextHash": digest, "start": 0, "end": len(text)}]}
    Path(str(original) + ".json").write_text(json.dumps(manifest, separators=(",", ":")))
    (source / "policy").mkdir()
    (source / "policy/application-prod.yaml").write_text("openwork:\n  auth:\n    otp:\n      enabled: false\n")
    sql(cid, f"""
        INSERT INTO den.den_organization(id,slug,name) VALUES ('org_trial','trial','Trial');
        INSERT INTO knowledge.kb_base(kb_no,organization_id,name,visibility)
          VALUES ('KB001','org_trial','Trial','restricted');
        INSERT INTO knowledge.kb_access(organization_id,kb_id,subject_type,subject_id)
          VALUES ('org_trial',1,'member','member1');
        INSERT INTO knowledge.kb_document(doc_no,organization_id,kb_id,file_name,file_ext,file_size,file_sha256,storage_path)
          VALUES ('DOC001','org_trial',1,'sample.txt','txt',{len(text)},'{digest}','{key}');
        INSERT INTO gateway.gw_usage_log(request_id,organization_id,user_id,provider_id,gateway_model_id,
          upstream_model_name,http_status,usage_purpose,turn_id,attempt_state,cost_state,reserved_tokens,reserved_cost)
          VALUES ('req1','org_trial','member1','p','alias','model',0,'answer','turn1','unknown','unmetered',100,2);
        ALTER DATABASE drill SET default_transaction_read_only = on;
    """)
    return original.relative_to(source)


def drill(tmp):
    """停止源实例后才创建目标，恢复不依赖原数据库或工作卷。"""
    source, backup, restored = (tmp / name for name in ("source", "backup", "restored"))
    versions = keys()
    with instance(tmp, source=True) as src:
        relative = seed(src, source)
        frozen = time.monotonic()
        before = snapshot(src)
        expected = checkpoint(source, before, versions)
        shutil.copytree(source, backup)
        dump = docker("exec", src, "pg_dump", "-Fc", "--create", "-U", "postgres", "drill")
    start = time.monotonic()
    with instance(tmp) as dst:
        # pg_dump 不含集群级角色。仅还原必要的角色名，禁止拷贝原密码或复用原连接。
        sql(dst, "CREATE ROLE openwork_migrator LOGIN; CREATE ROLE openwork_app LOGIN;", "postgres")
        # 归档会恢复源库的只读设置，仅为此次导入连接开启写入，验收连接仍须默认只读。
        docker("exec", "-i", "-e", "PGOPTIONS=-c default_transaction_read_only=off", dst,
               "pg_restore", "--exit-on-error", "--create", "-U", "postgres", "-d", "postgres", data=dump)
        if sql(dst, "SHOW default_transaction_read_only;").strip() != b"on":
            raise RuntimeError("恢复环境未保持只读")
        shutil.copytree(backup, restored)
        after = snapshot(dst)
        check_restored(expected, restored, after, versions)
        elapsed = time.monotonic() - start
        tables = sum(line.startswith((b"smart_admin.", b"den.", b"gateway.", b"knowledge.")) for line in after.splitlines())
        if not all(any(line.startswith(schema) for line in after.splitlines())
                   for schema in (b"smart_admin.", b"den.", b"gateway.", b"knowledge.")):
            raise RuntimeError("恢复缺少业务域")
        print(f"联合恢复通过，{tables} 张表，备份点至停库完成 {start-frozen:.2f}s，恢复核对 {elapsed:.2f}s")
        rejected = []

        def reject(label, rows, candidate):
            """故障注入必须真的被检测到。"""
            try:
                check_restored(expected, restored, rows, candidate)
            except ValueError:
                rejected.append(label)
                return
            raise RuntimeError(label + "未能阻断")

        reject("错误密钥", after, {**versions, "turn-v1": secrets.token_bytes(32)})
        for label, path in (("原件", restored / relative), ("定位清单", Path(str(restored / relative) + ".json")),
                            ("策略", restored / "policy/application-prod.yaml")):
            path.write_bytes(b"damaged")
            reject(label, after, versions)
            shutil.copyfile(backup / path.relative_to(restored), path)
        # 在孤立副本中制造与恢复点不同的成员授权。
        sql(dst, "SET default_transaction_read_only = off; UPDATE knowledge.kb_access SET subject_id='changed';")
        reject("授权差异", snapshot(dst), versions)
        print("演练成功阻断", "、".join(rejected))


if __name__ == "__main__":
    (ROOT / ".tmp").mkdir(exist_ok=True)
    try:
        with tempfile.TemporaryDirectory(prefix="restore-", dir=ROOT / ".tmp") as work:
            drill(Path(work))
    except subprocess.CalledProcessError as error:
        sys.exit(f"恢复演练 {error.cmd[1]} 失败，退出码 {error.returncode}")
    except (OSError, RuntimeError, ValueError, subprocess.TimeoutExpired) as error:
        sys.exit(f"恢复演练失败，{error}")
