#!/usr/bin/env python3
"""核查 backend/ Maven 依赖树中的开源许可证，检测高风险 GPL/AGPL 或 OpenWork EE 依赖。"""
import os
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


def extract_licenses(pom_path: Path) -> list[str]:
    if not pom_path.exists():
        return []
    try:
        tree = ET.parse(pom_path)
        root = tree.getroot()
        ns = {"m": root.tag.split("}")[0].strip("{")} if "}" in root.tag else {}
        xpath = ".//m:licenses/m:license/m:name" if ns else ".//licenses/license/name"
        return [el.text.strip() for el in root.findall(xpath, ns) if el.text and el.text.strip()]
    except Exception:
        return []


def main() -> int:
    proc = subprocess.run(
        ["mvn", "-f", str(POM), "test-compile", "dependency:list", "-DoutputAbsoluteArtifactFilename=false", "-DexcludeTransitive=false"],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        print(proc.stdout)
        print(proc.stderr, file=sys.stderr)
        return proc.returncode

    dep_re = re.compile(r"\[INFO\]\s+([A-Za-z0-9_.-]+):([A-Za-z0-9_.-]+):jar:([A-Za-z0-9_.-]+):([a-z]+)")
    deps: set[tuple[str, str, str, str]] = set()
    for line in proc.stdout.splitlines():
        m = dep_re.search(line)
        if m:
            g, a, v, scope = m.groups()
            if g != "com.haoz.openwork":
                deps.add((g, a, v, scope))

    forbidden_hits = []
    gpl_warnings = []
    license_counts: dict[str, int] = {}

    for g, a, v, scope in sorted(deps):
        pom_file = M2_REPO / Path(*g.split(".")) / a / v / f"{a}-{v}.pom"
        licenses = extract_licenses(pom_file)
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
        print("\n[注意] 检测到纯 GPL 依赖（需核实是否用于生产或替换）:")
        for w in gpl_warnings:
            print("  !", w)

    if forbidden_hits:
        print("\n[失败] 检测到禁止的 AGPL / EE 依赖:", file=sys.stderr)
        for h in forbidden_hits:
            print("  X", h, file=sys.stderr)
        return 1

    print("\n[PASS] 零 AGPL / OpenWork EE 依赖命中。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
