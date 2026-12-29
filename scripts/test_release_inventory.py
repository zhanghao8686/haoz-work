"""对小型真实 ZIP 和 Web 目录执行发行清单回归。"""
import unittest
import zipfile
from pathlib import Path
from tempfile import TemporaryDirectory

from release_inventory import inventory, verify


class ReleaseInventoryTest(unittest.TestCase):
    def setUp(self):
        """准备两个不同的 Web 包和一个后端包。"""
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.jar = self.root / "backend/sa-admin/target/sa-admin-prod-1.jar"
        self.jar.parent.mkdir(parents=True)
        with zipfile.ZipFile(self.jar, "w") as archive:
            archive.writestr("BOOT-INF/lib/demo-1.jar", b"sample")
            archive.writestr("BOOT-INF/classes/application.yaml", "spring:\n  profiles:\n    active: 'prod'\n")
        self.index = {"demo-1.jar": ["org.test", "demo", "1", ["MIT"]]}
        self.head = "a" * 40
        self.admin = self.root / "admin-web/dist"
        self.client = self.root / "client/apps/app/dist"
        for directory in (self.admin, self.client):
            (directory / "licenses").mkdir(parents=True)
            (directory / "index.html").write_text(directory.parent.name)
            (directory / "licenses/bundled-dependencies.txt").write_text("@scope/app@1.2.0\nMIT\nlicense\n")
        self.bom = inventory(self.root, self.head, self.index)

    def test_delivery(self):
        """实际分发清单不包含仅参与构建的依赖。"""
        self.index["unused.jar"] = ["org", "unused", "2", ["MIT"]]
        self.assertEqual(inventory(self.root, self.head, self.index), self.bom)
        self.assertEqual(len(self.bom["components"]), 3)
        verify(self.root, self.head, self.bom)

    def test_modified_missing_added_or_mixed(self):
        """保留原清单后，修改 Web、混用版本或切换提交都不能通过。"""
        with self.assertRaises(ValueError):
            verify(self.root, "b" * 40, self.bom)
        for value in ("changed", "app"):
            (self.admin / "index.html").write_text(value)
            with self.assertRaises(ValueError):
                verify(self.root, self.head, self.bom)
        (self.admin / "index.html").write_text("admin-web")
        (self.client / "extra.js").touch()
        with self.assertRaises(ValueError):
            verify(self.root, self.head, self.bom)
        (self.client / "extra.js").unlink()
        self.jar.unlink()
        with self.assertRaises(ValueError):
            verify(self.root, self.head, self.bom)

    def test_unknown_or_unsafe(self):
        """拒绝没有来源的依赖和指向分发目录外的软链。"""
        with self.assertRaises(ValueError):
            inventory(self.root, self.head, {})
        (self.client / "link").symlink_to(self.jar)
        with self.assertRaises(ValueError):
            inventory(self.root, self.head, self.index)

    def test_production_profile(self):
        """拒绝被原始模板覆盖、使用开发配置或缺少配置的生产 JAR。"""
        for profile in ("@profiles.active@", "dev", None):
            with self.subTest(profile=profile):
                with zipfile.ZipFile(self.jar, "w") as archive:
                    archive.writestr("BOOT-INF/lib/demo-1.jar", b"sample")
                    if profile:
                        archive.writestr("BOOT-INF/classes/application.yaml",
                                         f"spring:\n  profiles:\n    active: '{profile}'\n")
                with self.assertRaisesRegex(ValueError, "生产配置"):
                    inventory(self.root, self.head, self.index)
