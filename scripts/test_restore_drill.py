"""演练证据必须同时匹配库、文件集合和独立密钥。"""
import unittest
from tempfile import TemporaryDirectory
from pathlib import Path

from restore_drill import checkpoint, check_restored, keys


class RestoreTest(unittest.TestCase):
    def test_missing_or_changed_parts(self):
        """缺少定位清单、错误版本和回退到旧授权时拒绝放行。"""
        with TemporaryDirectory() as path:
            directory = Path(path)
            sidecar = directory / "document.json"
            sidecar.write_text("locator")
            stored = keys()
            original = checkpoint(directory, b"revoked", stored)
            check_restored(original, directory, b"revoked", stored)
            for rows, candidate in [(b"allowed", stored), (b"revoked", keys()), (b"revoked", {})]:
                with self.assertRaises(ValueError):
                    check_restored(original, directory, rows, candidate)
            sidecar.unlink()
            with self.assertRaises(ValueError):
                check_restored(original, directory, b"revoked", stored)
