"""验证隔离后端回归不能被旧报告或不完整的测试结果误导。"""
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from backend_reports import verify_reports


class BackendReportTest(unittest.TestCase):
    def setUp(self):
        """在临时目录模拟本次的三个模块。"""
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for module in ("openwork-common", "openwork-den", "sa-admin"):
            self.report(module)

    def report(self, module, suffix="current", cases="<testcase/>", count=1):
        """写入最小的 Surefire 样本。"""
        path = self.root / module / "target" / "surefire-reports" / f"TEST-Sample-{suffix}.xml"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'<testsuite tests="{count}" skipped="0" failures="0" errors="0">{cases}</testsuite>')
        return path

    def test_counts(self):
        """按模块归集真实用例。"""
        self.assertEqual(sum(verify_reports(self.root, "current").values()), 3)

    def test_missing_or_stale(self):
        """即使还有旧报告和其他模块也要阻断。"""
        self.report("openwork-den").unlink()
        self.report("openwork-den", "previous")
        with self.assertRaisesRegex(ValueError, "openwork-den"):
            verify_reports(self.root, "current")

    def test_failed_skipped_empty_and_malformed(self):
        """失败、跳过、空跑、伪汇总和解析错误均不可放行。"""
        for cases, count in [("", 0), ("", 1), ("<testcase>", 1)] + [
            (f"<testcase><{tag}/></testcase>", 1) for tag in ("skipped", "failure", "error")
        ]:
            with self.subTest(cases=cases, count=count):
                self.report("sa-admin", cases=cases, count=count)
                with self.assertRaisesRegex(ValueError, "sa-admin"):
                    verify_reports(self.root, "current")

    def test_new_module(self):
        """新模块只要加入测试也要纳入检查。"""
        path = self.root / "extra/src/test/java/FeatureTest.java"
        path.parent.mkdir(parents=True)
        path.touch()
        with self.assertRaisesRegex(ValueError, "extra"):
            verify_reports(self.root, "current")
