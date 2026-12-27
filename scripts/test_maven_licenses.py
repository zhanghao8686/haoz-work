"""验证 Maven 许可继承与风险识别。"""
import runpy
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

audit = runpy.run_path(str(Path(__file__).with_name("check-maven-licenses.py")))


class MavenLicenseTest(unittest.TestCase):
    def test_inherited_license_and_missing_parent(self):
        """本地父 POM 的许可必须生效，缺失和循环引用必须可见。"""
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            child = root / "child.pom"
            parent = root / "org/test/base/1/base-1.pom"
            parent.parent.mkdir(parents=True)
            ref = "<parent><groupId>org.test</groupId><artifactId>base</artifactId><version>1</version></parent>"
            child.write_text("<project>" + ref + "</project>")
            extract = audit["extract_licenses"]
            self.assertEqual(extract(child, root), [])
            parent.write_text(child.read_text())
            self.assertEqual(extract(child, root), [])
            parent.write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><licenses><license><name>AGPL-3.0</name></license></licenses></project>')
            self.assertEqual(extract(child, root), ["AGPL-3.0"])
            self.assertTrue(any(p.search(extract(child, root)[0]) for p in audit["FORBIDDEN_PATTERNS"]))
            child.write_text("<project>" + ref + "<licenses><license><name>MIT</name></license></licenses></project>")
            self.assertEqual(extract(child, root), ["MIT"])


if __name__ == "__main__":
    unittest.main()
