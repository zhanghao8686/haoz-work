"""按实际分发内容生成 CycloneDX 1.6 清单，并离线核对三个制品。"""
import argparse
import hashlib
import io
import json
import re
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WEB = ("admin-web/dist", "client/apps/app/dist")
INTERNAL = {"sa-base", "openwork-common", "openwork-den", "openwork-gateway"}


def sha256(path: Path) -> str:
    """分块读取，避免整个生产包进入内存。"""
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def hashes(value):
    """生成标准的 SHA-256 声明。"""
    return [{"alg": "SHA-256", "content": value}]


def library(group, name, version, licenses):
    """保留原始许可名称，避免自行推断双许可的选择。"""
    if not licenses or any(not label or label == "REVIEW" for label in licenses):
        raise ValueError("未识别组件许可 " + name)
    return {"type": "library", "group": group, "name": name, "version": version,
            "licenses": [{"license": {"name": label}} for label in licenses]}


def java_libraries(jar, index):
    """逐个匹配 Spring Boot 内嵌 JAR，构建期依赖不计入发行包。"""
    components = []
    with zipfile.ZipFile(jar) as archive:
        # 只接受本仓模板生成的生产配置，避免模板覆盖或误用开发环境。
        config = "BOOT-INF/classes/application.yaml"
        if archive.namelist().count(config) != 1 or not re.search(
            rb"(?m)^spring:\r?\n  profiles:\r?\n    active: 'prod'\r?$", archive.read(config)
        ):
            raise ValueError("JAR 缺少有效的生产配置 spring.profiles.active")
        names = [p for p in archive.namelist() if p.startswith("BOOT-INF/lib/") and p.endswith(".jar")]
        if not names or len(names) != len(set(names)):
            raise ValueError("缺失或重复的 JAR 组件")
        for path in sorted(names):
            name = path.removeprefix("BOOT-INF/lib/")
            content = archive.read(path)
            internal = re.fullmatch(r"(.+?)-(\d[^/]+)\.jar", name)
            if name in index:
                component = library(*index[name])
            elif internal and internal[1] in INTERNAL and internal[2] == jar.stem.removeprefix("sa-admin-prod-"):
                component = library("com.haoz.openwork", internal[1], internal[2], ["MIT"])
            elif internal and internal[1] == "spring-boot-jarmode-tools":
                # 该工具由重打包插件加入，不在应用的 dependency:list 内。
                with zipfile.ZipFile(io.BytesIO(content)) as tools:
                    license_text = tools.read("META-INF/LICENSE.txt")
                    if not re.match(rb"\s*Apache License\s+Version 2\.0,", license_text):
                        raise ValueError("请复核 Spring Boot 工具许可")
                component = library("org.springframework.boot", internal[1], internal[2], ["Apache-2.0"])
            else:
                raise ValueError("缺少 JAR 来源 " + name)
            component["hashes"] = hashes(hashlib.sha256(content).hexdigest())
            components.append(component)
    return components


def web_libraries(directory):
    """读取 Rollup 按实际入包模块生成的版本与许可声明。"""
    text = (directory / "licenses/bundled-dependencies.txt").read_text(encoding="utf-8")
    components = []
    for entry in text.strip().split("\n\n" + "=" * 72 + "\n\n"):
        key, label, body = entry.split("\n", 2)
        package, version = key.rsplit("@", 1)
        if not package or not version or not body.strip():
            raise ValueError("Web 依赖清单不完整")
        group, _, name = package.rpartition("/")
        components.append(library(group, name, version, [label]))
    return components


def artifacts(root, head):
    """限定三个制品位置。目录摘要由排序后的相对文件名和文件摘要共同决定。"""
    jars = list((root / "backend/sa-admin/target").glob("sa-admin-prod-*.jar"))
    if len(jars) != 1 or jars[0].is_symlink() or not jars[0].is_file():
        raise ValueError("需要唯一的生产 JAR")
    jar = jars[0]
    result = [{"type": "application", "name": jar.relative_to(root).as_posix(),
               "version": head, "description": "Java 17", "hashes": hashes(sha256(jar))}]
    for name in WEB:
        directory = root / name
        if directory.is_symlink() or not (directory / "index.html").is_file():
            raise ValueError("缺少 Web 入口或使用软链")
        files = []
        for path in sorted(directory.rglob("*")):
            if path.is_symlink() or not (path.is_dir() or path.is_file()):
                raise ValueError("制品内存在软链或特殊文件")
            if path.is_file():
                files.append({"type": "file", "name": path.relative_to(directory).as_posix(),
                              "hashes": hashes(sha256(path))})
        digest = hashlib.sha256(json.dumps(files, sort_keys=True).encode()).hexdigest()
        result.append({"type": "application", "name": name, "version": head,
                       "description": "Web", "hashes": hashes(digest), "components": files})
    return result


def inventory(root, head, index):
    """用同一 Git 提交关联制品和实际组件。"""
    apps = artifacts(root, head)
    apps[0]["components"] = java_libraries(root / apps[0]["name"], index)
    for app in apps[1:]:
        app["components"].extend(web_libraries(root / app["name"]))
    return {"bomFormat": "CycloneDX", "specVersion": "1.6", "version": 1,
            "metadata": {"component": {"type": "application", "name": "haoz-work", "version": head}},
            "components": apps}


def verify(root, head, bom):
    """完全离线复算文件集合与摘要，拒绝用新 HEAD 验收旧制品。"""
    if bom["metadata"]["component"]["version"] != head or len(bom["components"]) != 3:
        raise ValueError("版本或制品数量不符")
    for actual, expected in zip(artifacts(root, head), bom["components"]):
        for key in ("name", "version", "hashes"):
            if actual[key] != expected[key]:
                raise ValueError("制品与清单不一致 " + actual["name"])
        if actual.get("components", []) != [item for item in expected["components"] if item["type"] == "file"]:
            raise ValueError("文件明细不一致")


def main():
    """CI 生成清单，交付复核只需独立取得的清单摘要和对应提交。"""
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--maven", type=Path)
    mode.add_argument("--verify", metavar="SHA256")
    parser.add_argument("--bom", type=Path, default=ROOT / ".tmp/haoz-work.cdx.json")
    args = parser.parse_args()
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    if args.maven:
        if subprocess.check_output(["git", "status", "--porcelain"], cwd=ROOT):
            sys.exit("需要干净检出")
        bom = inventory(ROOT, head, json.loads(args.maven.read_text(encoding="utf-8")))
        args.bom.parent.mkdir(parents=True, exist_ok=True)
        args.bom.write_text(json.dumps(bom, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    elif sha256(args.bom) != args.verify:
        sys.exit("清单摘要与已核准值不一致")
    verify(ROOT, head, json.loads(args.bom.read_text(encoding="utf-8")))
    print("三件制品核对通过，清单 SHA-256", sha256(args.bom))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, zipfile.BadZipFile) as exc:
        sys.exit(f"清单检查失败，{exc}")
