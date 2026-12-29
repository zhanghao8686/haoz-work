"""用生产运行层和本地实包，在全新 Compose 项目内验证 HTTPS 首装及重启。"""
import base64
import http.client
import json
import os
import secrets
import shutil
import ssl
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OWNER = "owner@example.invalid"


def password():
    """为单次演练生成独立密码。"""
    return "Aa7!" + secrets.token_hex(16)


def environment(tmp):
    """仅透传寻找工具所需的环境，禁止加载开发者的业务配置。"""
    env = {key: os.environ[key] for key in ("PATH", "HOME")}
    env.update(DB_NAME="smoke", HAOZ_TLS_DIR=str(tmp / "tls"), HAOZ_POLICY_DIR=str(tmp / "policy"),
               ADMIN_INIT_USERNAME="testadmin", OPENWORK_BOOTSTRAP_ORG_SLUG="trial",
               OPENWORK_BOOTSTRAP_OWNER_EMAIL=OWNER)
    for name in ("PG_SUPERUSER_PASSWORD", "DB_MIGRATOR_PASSWORD", "DB_PASSWORD", "REDIS_PASSWORD",
                 "KNIFE4J_PASSWORD", "ADMIN_INIT_PASSWORD", "OPENWORK_BOOTSTRAP_OWNER_PASSWORD"):
        env[name] = password()
    for key in ("MASTER", "TURN", "DIGEST"):
        env[f"OPENWORK_CRYPTO_{key}_KEY_V1"] = base64.b64encode(secrets.token_bytes(32)).decode()
    return env


def require_response(label, status, body, expected, fields):
    """只输出阶段和状态，不把响应中的会话或验证码带入日志。"""
    try:
        result = json.loads(body)
    except ValueError:
        result = None
    if status != expected or not isinstance(result, dict) or any(result.get(k) != v for k, v in fields.items()):
        raise RuntimeError(f"{label} 响应不符，HTTP {status}")
    return result


def probe(port, tls, owner_password):
    """经 Nginx 读取静态资源，验证管理协议、禁用通道和实际成员身份。"""
    context = ssl.create_default_context(cafile=str(tls / "fullchain.pem"))

    def request(path, data=None, headers=None):
        """每次使用新连接，避免复用重启前的会话。"""
        conn = http.client.HTTPSConnection("127.0.0.1", port, context=context, timeout=12)
        try:
            conn.request("GET" if data is None else "POST", path,
                         None if data is None else json.dumps(data), headers or {"Content-Type": "application/json"})
            response = conn.getresponse()
            return response.status, response.read()
        finally:
            conn.close()

    status, body = request("/admin/")
    if status != 200 or body != (ROOT / "admin-web/dist/index.html").read_bytes():
        raise RuntimeError("管理端静态入口与构建结果不一致")
    require_response("管理 API", *request("/api/login/getCaptcha"), 200, {"ok": True})
    require_response("SSO", *request("/v1/auth/sso/discover?email=owner%40example.invalid"), 200, {"ssoEnabled": False})
    require_response("OTP", *request("/api/auth/email-otp/send-verification-otp", {"email": OWNER}), 503, {})
    # Nginx 在读取请求体前就应按 Content-Length 拒绝过大的上传。
    path = "/api/admin/openwork/den/org/trial/kbs/1/documents/upload"
    require_response("上传限制", *request(path, {}, {"Content-Length": str(33 * 1024 * 1024)}),
                     200, {"ok": False, "code": 30001})
    login = require_response("首次组织登录", *request("/v1/auth/login", {"email": OWNER, "password": owner_password}), 200, {})
    if not login.get("token") or not login.get("activeOrgId"):
        raise RuntimeError("登录后缺少组织或会话")
    return login["activeOrgId"]


def prepare(tmp, env):
    """只将三方许可和待验产物放入构建上下文，临时证书始终留在上下文外。"""
    tls = tmp / "tls"
    tls.mkdir()
    (tmp / "policy").mkdir()
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                    "-subj", "/CN=localhost", "-addext", "subjectAltName=IP:127.0.0.1",
                    "-keyout", str(tls / "privkey.pem"), "-out", str(tls / "fullchain.pem")],
                   env=env, check=True, capture_output=True)
    context = tmp / "context"
    context.mkdir()
    for name in ("LICENSE", "THIRD_PARTY_NOTICES.md"):
        shutil.copy(ROOT / name, context)
    shutil.copytree(ROOT / "licenses", context / "licenses")
    shutil.copytree(ROOT / "deploy/nginx", context / "deploy/nginx")
    shutil.copytree(ROOT / "admin-web/dist", context / "build/admin-web/dist")
    jars = list((ROOT / "backend/sa-admin/target").glob("sa-admin-prod-*.jar"))
    if len(jars) != 1:
        raise RuntimeError("请先构建唯一生产 JAR")
    target = context / "build/backend/sa-admin/target"
    target.mkdir(parents=True)
    shutil.copy(jars[0], target)
    return context


def validate_ports(services):
    """加载真实合并结果，启动前拒绝任何非回环或额外映射。"""
    bindings = [(name, port.get("host_ip"), port["target"])
                for name, service in services.items() for port in service.get("ports", [])]
    if bindings != [("web-gateway", "127.0.0.1", 443)]:
        raise RuntimeError("演练只能在回环地址开放一个 HTTPS 端口")


def smoke(tmp):
    """创建独立卷并复用生产 Dockerfile 的最后一阶段，退出时只清理本次资源。"""
    env = environment(tmp)
    name = "haoz-smoke-" + secrets.token_hex(6)
    context = prepare(tmp, env)
    override = tmp / "smoke.yml"
    override.write_text(f"""services:
  backend:
    image: {name}-backend
  web-gateway:
    image: {name}-admin-web
    ports: !override ["127.0.0.1::443"]
    networks: [default, entry]
networks:
  default:
    internal: true
  entry: {{}}
""")
    command = ["docker", "compose", "--env-file", "/dev/null", "-p", name,
               "-f", "deploy/docker-compose.prod.yml", "-f", str(override)]

    def compose(*args):
        """不打印可能携带本轮凭据的编排输出。"""
        return subprocess.check_output([*command, *args], cwd=ROOT, env=env,
                                       text=True, stderr=subprocess.PIPE, timeout=210).strip()

    validate_ports(json.loads(compose("config", "--format", "json"))["services"])
    images = []
    try:
        for part in ("backend", "admin-web"):
            source = (ROOT / f"deploy/Dockerfile.{part}").read_text()
            # 用已验收的同一份产物替换构建阶段，不在演练中重新从网络拉依赖。
            dockerfile = "FROM scratch AS builder\nCOPY build/ /build/\nFROM " + source.rsplit("\nFROM ", 1)[1]
            image = f"{name}-{part}"
            subprocess.run(["docker", "build", "--network=none", "-t", image, "-f", "-", str(context)],
                           input=dockerfile, text=True, env=env, capture_output=True, check=True, timeout=180)
            images.append(image)
        owner_password = env["OPENWORK_BOOTSTRAP_OWNER_PASSWORD"]
        previous = None
        for step in ("首次启动", "撤下引导配置后重建"):
            print(step, flush=True)
            compose("up", "--no-build", "--pull", "missing", "-d", "--wait", "--wait-timeout", "150")
            address, port = compose("port", "web-gateway", "443").rsplit(":", 1)
            if address != "127.0.0.1":
                raise RuntimeError("反代必须只监听回环地址")
            if previous:
                compose("exec", "-T", "backend", "sh", "-ec",
                        'test -z "$ADMIN_INIT_PASSWORD$OPENWORK_BOOTSTRAP_OWNER_PASSWORD$OPENWORK_BOOTSTRAP_ORG_SLUG"')
            active = probe(int(port), tmp / "tls", owner_password)
            if previous and previous != active:
                raise RuntimeError("重建后组织发生变化")
            print("HTTPS 静态资源、管理 API、SSO 关闭、OTP 503、上传限制、组织登录通过")
            if not previous:
                for key in list(env):
                    if key.startswith(("ADMIN_INIT_", "OPENWORK_BOOTSTRAP_")):
                        del env[key]
                compose("rm", "-sf", "web-gateway", "backend")
            previous = active
    finally:
        try:
            compose("down", "--volumes", "--timeout", "5")
        finally:
            for image in images:
                subprocess.run(["docker", "image", "rm", image], env=env, capture_output=True, check=True)


if __name__ == "__main__":
    (ROOT / ".tmp").mkdir(exist_ok=True)
    try:
        with tempfile.TemporaryDirectory(prefix="smoke-", dir=ROOT / ".tmp") as work:
            smoke(Path(work))
    except subprocess.CalledProcessError as exc:
        sys.exit(f"演练命令 {exc.cmd[0]} {exc.cmd[1]} 失败，退出码 {exc.returncode}")
    except (OSError, RuntimeError, subprocess.TimeoutExpired, http.client.HTTPException) as exc:
        sys.exit(f"HTTPS 演练失败，{exc}")
