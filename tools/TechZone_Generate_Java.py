#!/usr/bin/env python3
"""Generate TechZone Java with the Visual Paradigm enum template correction."""

import argparse
from contextlib import closing
import os
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import tempfile
import sys


def installation_paths(installation):
    for app in (installation / "Application", installation):
        templates = app / "resources" / "instantgenerator" / "java"
        for command in ("InstantGenerator.bat", "InstantGenerator.cmd", "InstantGenerator.sh"):
            launcher = app / "scripts" / command
            if launcher.is_file() and (templates / "JavaClass.vm").is_file():
                return launcher, templates
    raise SystemExit("Không tìm thấy scripts/InstantGenerator và resources/instantgenerator/java trong thư mục Visual Paradigm.")


def java_model(project):
    query = """
        WITH RECURSIVE scope(id, kind, name, package) AS (
            SELECT ID, MODEL_TYPE, NAME, NAME FROM MODEL_ELEMENT
            WHERE MODEL_TYPE = 'Package' AND PARENT_ID IS NULL AND NAME = 'techzone'
            UNION ALL
            SELECT m.ID, m.MODEL_TYPE, m.NAME,
                   s.package || CASE WHEN m.MODEL_TYPE = 'Package' THEN '/' || m.NAME ELSE '' END
            FROM MODEL_ELEMENT m
            JOIN scope s ON m.PARENT_ID = s.id
            WHERE s.kind = 'Package'
        )
        SELECT scope.package, scope.name, CAST(m.DEFINITION AS TEXT)
        FROM scope JOIN MODEL_ELEMENT m ON m.ID = scope.id
        WHERE scope.kind IN ('Class', 'Interface', 'Enumeration')
    """
    manifest = {}
    names = set()
    with closing(sqlite3.connect(project.as_uri() + "?mode=ro", uri=True)) as database:
        for package, name, definition in database.execute(query):
            path = Path(package, name + ".java")
            portable_name = path.as_posix().casefold()
            if portable_name in names:
                raise SystemExit(f"Trùng đường dẫn Java trong mô hình: {path}")
            names.add(portable_name)
            manifest[path] = re.findall(r'"([A-Za-z_$][\w$]*)":EnumerationLiteral \{', definition)
    if not manifest:
        raise SystemExit("Không tìm thấy Java model trong package techzone.")
    return manifest


def verify_java(output, expected):
    actual = {path.relative_to(output) for path in output.rglob("*.java")}
    if actual != expected.keys():
        missing = sorted(str(p) for p in expected.keys() - actual)
        extra = sorted(str(p) for p in actual - expected.keys())
        raise SystemExit(f"File Java chưa khớp mô hình. Thiếu {missing}. Thừa {extra}.")
    count = 0
    for path, literals in expected.items():
        text = (output / path).read_text(encoding="utf-8-sig")
        package = ".".join(path.parent.parts)
        if not re.search(rf"(?m)^\s*package\s+{re.escape(package)}\s*;", text):
            raise SystemExit(f"{path}: package phải là {package}")
        if not literals:
            continue
        enum = re.search(rf'\benum\s+{re.escape(path.stem)}\b[^{{]*\{{([^;}}]*)', text, re.S)
        constants = re.findall(r'[A-Za-z_$][\w$]*', enum[1]) if enum else []
        if constants != literals:
            raise SystemExit(f"{path}: mong đợi {literals}, nhận {constants}")
        count += 1
    return count


def publish_java(generated, output, expected, overwrite):
    actual = {path.relative_to(output) for path in (output / "techzone").rglob("*.java")}
    extra = actual - expected.keys()
    if extra:
        paths = ", ".join(sorted(p.as_posix() for p in extra))
        raise SystemExit(f"Thư mục đích có Java ngoài mô hình: {paths}. Hãy xuất vào một thư mục mới để so diff.")

    changed = []
    for path in sorted(expected):
        destination = output / path
        if destination.exists():
            new_text = (generated / path).read_text(encoding="utf-8-sig")
            if destination.read_text(encoding="utf-8-sig") == new_text:
                continue
            if not overwrite:
                raise SystemExit(f"{path} khác mã đã sinh. Xuất ra thư mục khác để so diff hoặc dùng --overwrite nếu muốn thay thế.")
        changed.append(path)

    for path in changed:
        destination = output / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False) as item:
            temporary = Path(item.name)
        try:
            shutil.copy2(generated / path, temporary)
            temporary.replace(destination)
        finally:
            temporary.unlink(missing_ok=True)
    return len(changed)


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--vp", required=True, type=Path, help="Thư mục cài Visual Paradigm")
    parser.add_argument("--project", required=True, type=Path, help="Đường dẫn file .vpp")
    parser.add_argument("--out", required=True, type=Path, help="Thư mục sinh mã Java")
    parser.add_argument("--overwrite", action="store_true", help="Thay các file Java khác nội dung đã xuất")
    args = parser.parse_args()

    launcher, stock_templates = installation_paths(args.vp.resolve())
    project = args.project.resolve(strict=True)
    output = args.out.resolve()
    expected = java_model(project)
    with tempfile.TemporaryDirectory(prefix="techzone-vp-java-") as scratch:
        temp = Path(scratch)
        safe_project = temp / project.name
        shutil.copyfile(project, safe_project)
        templates = temp / "java-templates"
        shutil.copytree(stock_templates, templates)

        # VP 18.1 can write an enum twice, ending with JavaClass.vm.
        # Delegate that rendering to the same enum template used by VP.
        class_template = templates / "JavaClass.vm"
        original = class_template.read_text(encoding="utf-8-sig")
        class_template.write_text(
            '#if( $class.valueLiteralCount() > 0 )\n'
            '#parse("$template-dir/JavaEnum.vm")\n'
            '#else\n' + original + '\n#end\n',
            encoding="utf-8",
        )

        generated = temp / "generated"
        generated.mkdir()
        command = [
            str(launcher), "-project", str(safe_project), "-out", str(generated),
            "-lang", "Java", "-template", str(templates),
        ]
        if launcher.suffix.lower() == ".sh":
            command.insert(0, "bash")
        subprocess.run(command, cwd=launcher.parent, env={**os.environ, "HEADLESS": "true"}, check=True)

        count = verify_java(generated, expected)
        changed = publish_java(generated, output, expected, args.overwrite)
    print(f"Đã kiểm tra {len(expected)} file Java và literal của {count} enum UML.")
    print(f"Đã ghi {changed} file Java vào {output}.")


if __name__ == "__main__":
    main()
