"""只接受本轮隔离回归生成的 Surefire XML，不输出用例正文。"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def verify_reports(backend: Path, suffix: str) -> dict[str, int]:
    """固定已有测试模块的下限，新增测试模块自动纳入。"""
    modules = {"openwork-common", "openwork-den", "sa-admin"}
    modules.update(path.relative_to(backend).parts[0] for path in backend.glob("*/src/test/java/**/*Test.java"))
    counts = {}
    for module in sorted(modules):
        directory = backend / module / "target/surefire-reports"
        count = 0
        for path in directory.glob(f"TEST-*-{suffix}.xml"):
            try:
                suite = ET.parse(path).getroot()
                cases = suite.findall("testcase")
                if suite.tag != "testsuite" or len(cases) != int(suite.attrib["tests"]):
                    raise ValueError()
                if any(int(suite.attrib[key]) for key in ("errors", "failures", "skipped")):
                    raise ValueError()
                if any(case.find(key) is not None for case in cases for key in ("error", "failure", "skipped")):
                    raise ValueError()
                count += len(cases)
            except (KeyError, ValueError, ET.ParseError, OSError):
                raise ValueError(f"{module} 存在失败、跳过或损坏的报告") from None
        if not count:
            raise ValueError(f"{module} 本轮没有实际执行用例")
        counts[module] = count
    return counts


if __name__ == "__main__":
    try:
        results = verify_reports(Path(__file__).resolve().parents[1] / "backend", sys.argv[1])
    except ValueError as error:
        sys.exit(str(error))
    print("后端实际通过", sum(results.values()), "项", results)
