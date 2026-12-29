"""验证生产演练的隔离边界和真实响应判定。"""
import unittest
from pathlib import Path
from unittest.mock import patch

from production_smoke import environment, require_response


class SmokeTest(unittest.TestCase):
    def test_no_host_credentials(self):
        """不得从运行者的环境继承模型、SMTP 或应用凭据。"""
        with patch.dict("os.environ", {"MAIL_PASSWORD": "host", "DB_PASSWORD": "host", "OPENWORK_AUTH_OTP_ENABLED": "true"}):
            env = environment(Path("."))
        self.assertNotIn("MAIL_PASSWORD", env)
        self.assertNotIn("OPENWORK_AUTH_OTP_ENABLED", env)
        self.assertNotEqual(env["DB_PASSWORD"], "host")
        self.assertNotEqual(env["OPENWORK_CRYPTO_TURN_KEY_V1"], env["OPENWORK_CRYPTO_MASTER_KEY_V1"])

    def test_refuse_html_or_false_success(self):
        """防止 SPA 页面和 HTTP 200 业务失败伪装成功，检查报错不回显正文。"""
        for body in (b"<html>private</html>", b'{"ok":false,"token":"private"}'):
            with self.assertRaises(RuntimeError) as error:
                require_response("captcha", 200, body, 200, {"ok": True})
            self.assertNotIn("private", str(error.exception))
        with self.assertRaises(RuntimeError):
            require_response("OTP", 200, b"{}", 503, {})

    def test_private_ports_only(self):
        """若 Compose 未覆盖生产端口，必须在启动前停止。"""
        from production_smoke import validate_ports
        services = {"web-gateway": {"ports": [{"host_ip": "127.0.0.1", "target": 443}]}}
        validate_ports(services)
        services["web-gateway"]["ports"].append({"target": 443})
        with self.assertRaises(RuntimeError):
            validate_ports(services)
