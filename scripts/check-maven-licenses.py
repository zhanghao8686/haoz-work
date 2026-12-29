#!/usr/bin/env python3
"""核查 backend/ Maven 依赖树中的开源许可证，检测高风险 GPL/AGPL 或 OpenWork EE 依赖。"""
import argparse
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
POM = ROOT / "backend" / "pom.xml"
M2_REPO = Path.home() / ".m2" / "repository"

FORBIDDEN_PATTERNS = [
    re.compile(r"\bAGPL\b", re.I),
    re.compile(r"Affero General Public", re.I),
    re.compile(r"OpenWork Enterprise Edition", re.I),
    re.compile(r"LicenseRef-OpenWork-EE", re.I),
]
# 纯 GPL（排除带 Classpath Exception / LGPL / Dual MIT/Apache）作为告警核查
STRICT_GPL_RE = re.compile(r"\bGPL\b|General Public License", re.I)
SAFE_DUAL_RE = re.compile(r"Apache|MIT|BSD|EPL|EDL|CDDL|LGPL|Classpath|MPL", re.I)


def extract_licenses(pom_path: Path, repo: Path = M2_REPO) -> list[str]:
    """只查当前项目的声明和本地父链，避免误用插件许可或解析任意外部路径。"""
    seen = set()
    while pom_path.is_file() and pom_path not in seen:
        seen.add(pom_path)
        try:
            root = ET.parse(pom_path).getroot()
        except (ET.ParseError, OSError):
            return []
        names = [el.text.strip() for el in root.findall("./{*}licenses/{*}license/{*}name")
                 if el.text and el.text.strip()]
        if names:
            return names
        coords = [(root.findtext("./{*}parent/{*}" + key) or "").strip()
                  for key in ("groupId", "artifactId", "version")]
        if not all(re.fullmatch(r"[\w-][\w.+-]*", value) for value in coords):
            return []
        group, artifact, version = coords
        pom_path = repo.joinpath(*group.split("."), artifact, version, f"{artifact}-{version}.pom")
    return []


def main() -> int:
    """检查直接和传递依赖，无法确认许可时阻断验收。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--inventory", type=Path, help="将通过初筛的依赖坐标与许可写入临时目录")
    args = parser.parse_args()
    proc = subprocess.run(
        ["mvn", *(["-o"] if args.offline else []), "-B", "-ntp", "-f", str(POM), "-Pprod", "test-compile", "dependency:list", "-DoutputAbsoluteArtifactFilename=false", "-DexcludeTransitive=false"],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        print("Maven 依赖清单生成失败，请单独排查构建环境。", file=sys.stderr)
        return proc.returncode

    dep_re = re.compile(r"\[INFO\]\s+([A-Za-z0-9_.-]+):([A-Za-z0-9_.-]+):jar:(?:([\w.-]+):)?([\w.+-]+):(compile|provided|runtime|test|system)\b")
    deps = set()
    index = {}
    for line in proc.stdout.splitlines():
        m = dep_re.search(line)
        if m:
            g, a, classifier, v, scope = m.groups()
            if g != "com.haoz.openwork":
                deps.add((g, a, v, scope, classifier or ""))

    if not deps:
        print("未识别到外部依赖，无法验收。", file=sys.stderr)
        return 1
    forbidden_hits = []
    unknown = []
    gpl_warnings = []
    license_counts: dict[str, int] = {}

    for g, a, v, scope, classifier in sorted(deps):
        pom_file = M2_REPO / Path(*g.split(".")) / a / v / f"{a}-{v}.pom"
        licenses = extract_licenses(pom_file)
        filename = f"{a}-{v}" + (f"-{classifier}" if classifier else "") + ".jar"
        entry = [g, a, v, licenses]
        if index.setdefault(filename, entry) != entry:
            sys.exit("存在同名异源的 Maven 组件，请核实 " + filename)
        if not licenses:
            unknown.append(f"{g}:{a}:{v}")
        joined = " | ".join(licenses) if licenses else "UNSPECIFIED_IN_LOCAL_POM"
        license_counts[joined] = license_counts.get(joined, 0) + 1
        if any(p.search(joined) for p in FORBIDDEN_PATTERNS):
            forbidden_hits.append(f"{g}:{a}:{v} ({scope}) -> {joined}")
        elif STRICT_GPL_RE.search(joined) and not SAFE_DUAL_RE.search(joined):
            gpl_warnings.append(f"{g}:{a}:{v} ({scope}) -> {joined}")

    print(f"扫描外部 Maven 依赖总数: {len(deps)}")
    print("主要许可证分布 (Top 10):")
    for lic, cnt in sorted(license_counts.items(), key=lambda x: -x[1])[:10]:
        print(f"  - {cnt:3d}  {lic}")

    if gpl_warnings:
        print("\n[注意] GPL 相关文本命中（含双许可或 LGPL，须结合实际制品复核）:")
        for w in gpl_warnings:
            print("  !", w)

    if unknown:
        print("待核实许可 " + ", ".join(sorted(set(unknown))), file=sys.stderr)
    if forbidden_hits:
        print("\n[失败] 检测到禁止的 AGPL / EE 依赖:", file=sys.stderr)
        for h in forbidden_hits:
            print("  X", h, file=sys.stderr)
        return 1

    if unknown:
        return 1
    if args.inventory:
        args.inventory.parent.mkdir(parents=True, exist_ok=True)
        args.inventory.write_text(json.dumps(index, sort_keys=True), encoding="utf-8")
    print("\n[PASS] 零 AGPL / OpenWork EE 依赖命中。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
