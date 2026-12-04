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
import hashlib
import json
import base64
import datetime
import uuid


ROOT=Path(__file__).resolve().parents[1]


def prepare_dependencies():
    """Resolve runtime/compile JARs from pom only; works when main Java is absent."""
    pom=ROOT/'pom.xml';digest=hashlib.sha256(pom.read_bytes()).hexdigest()
    base=ROOT/'out/codegen/dependencies';cache=base/digest;receipt=cache/'complete.json'
    if receipt.exists():
        saved=json.loads(receipt.read_text('utf8'));jars={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in cache.glob('*.jar')}
        if saved!=dict(root=str(ROOT),pomSha256=digest,jars=jars) or not jars:raise SystemExit('Codegen dependency cache changed; choose an explicit reviewed --classpath')
        return str(cache/'*')
    if cache.exists():raise SystemExit('Incomplete dependency cache; retain it for review and use --classpath')
    if not shutil.which('docker'):raise SystemExit('Provide --classpath or start Docker to resolve dependencies from pom.xml')
    base.mkdir(parents=True,exist_ok=True);cache.mkdir()
    print('Prepare Java dependencies from pom.xml with an owned temporary Maven container',flush=True)
    with (cache/'maven.log').open('w',encoding='utf8') as log:
        subprocess.run(['docker','run','--rm','--label','techzone.codegen.root='+ROOT.as_posix(),
            '--mount','type=bind,src='+str(pom)+',dst=/work/pom.xml,readonly',
            '--mount','type=bind,src='+str(cache)+',dst=/deps','--workdir','/work',
            'maven:3.9.11-eclipse-temurin-21','mvn','-B','dependency:copy-dependencies',
            '-DincludeScope=runtime','-DoutputDirectory=/deps'],stdout=log,stderr=subprocess.STDOUT,check=True,timeout=900)
    jars={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in cache.glob('*.jar')}
    if not jars:raise SystemExit('Maven did not provide the application dependencies')
    completed=cache/'complete.new'
    completed.write_text(json.dumps(dict(root=str(ROOT),pomSha256=digest,jars=jars),indent=2),encoding='utf8');completed.replace(receipt)
    return str(cache/'*')


def implementation_output(output):
    output=output.resolve();java_root=(ROOT/'src/main/java').resolve()
    if output==java_root/'techzone':return java_root
    if output==java_root:return output
    require_review_output(output)
    return output


def publish_implementation(generated,output,expected,overwrite):
    """Publish a checked full implementation, with a recovery journal and rollback."""
    actual={p.relative_to(output) for p in output.rglob('*.java')} if output.exists() else set()
    if actual-expected.keys():raise SystemExit('Java files outside the implementation model; refusing to remove or overwrite them')
    changes=[]
    for path in sorted(expected):
        destination=output/path
        if not destination.resolve().is_relative_to(output):raise SystemExit('Implementation target escaped the output directory')
        before=destination.read_bytes() if destination.exists() else None;after=(generated/path).read_bytes()
        if before is not None and before.decode('utf-8-sig').replace('\r\n','\n')==after.decode('utf-8-sig').replace('\r\n','\n'):continue
        if before is not None and not overwrite:raise SystemExit(str(path)+' differs; use --overwrite only after reviewing this implementation change')
        changes.append((destination,before,after))
    if not changes:return 0
    name=datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%S')+'-'+uuid.uuid4().hex[:8]
    journal=ROOT/'out/codegen/recovery'/name/'publish.json';journal.parent.mkdir(parents=True)
    snapshot=dict(status='PREPARED',output=str(output),files=[dict(path=p.relative_to(output).as_posix(),before=None if b is None else base64.b64encode(b).decode(),afterSha256=hashlib.sha256(a).hexdigest()) for p,b,a in changes])
    journal.write_text(json.dumps(snapshot,indent=2),encoding='utf8');os.chmod(journal,0o600)
    written=[]
    try:
        for destination,before,after in changes:
            current=destination.read_bytes() if destination.exists() else None
            if current!=before:raise RuntimeError('Source changed during publication: '+str(destination))
            destination.parent.mkdir(parents=True,exist_ok=True)
            with tempfile.NamedTemporaryFile(dir=destination.parent,delete=False) as item:
                temporary=Path(item.name);item.write(after)
            try:temporary.replace(destination)
            finally:temporary.unlink(missing_ok=True)
            written.append((destination,before,after))
        snapshot['status']='PUBLISHED'
    except BaseException:
        conflicts=[]
        for destination,before,after in reversed(written):
            if not destination.exists() or destination.read_bytes()!=after:conflicts.append(str(destination));continue
            if before is None:destination.unlink()
            else:destination.write_bytes(before)
        snapshot.update(status='ROLLBACK_CONFLICT' if conflicts else 'ROLLED_BACK',conflicts=conflicts)
        raise
    finally:journal.write_text(json.dumps(snapshot,indent=2),encoding='utf8')
    return len(changes)


def require_review_output(output, source_root=None):
    source = (source_root or Path(__file__).resolve().parents[1] / "src").resolve()
    output = output.resolve()
    if output.is_relative_to(source) or source.is_relative_to(output):
        raise SystemExit("Không sinh skeleton vào source ứng dụng. Chọn thư mục review mới dưới out/reports/.")


def validate_generator_log(output):
    """VP can return zero even after reporting invalid model operations."""
    failures = re.findall(r'(?im)^.*(?:ignore duplicate operation|JavaDuplicateOperationWarning|StackOverflowError|^\s*\[Error\]).*$', output)
    if failures:
        raise SystemExit('Visual Paradigm reported generator errors; no Java was published:\n' + '\n'.join(failures[:12]))


def compile_java(generated, javac, classpath):
    """Compile only the real generator output; never fill missing types with test stubs."""
    with tempfile.TemporaryDirectory(prefix="techzone-vp-compile-") as scratch:
        temp = Path(scratch)
        args = temp / "sources.args"
        args.write_text("\n".join('"'+p.as_posix()+'"' for p in sorted(generated.rglob("*.java"))), encoding="utf8")
        command = [str(javac), "--release", "21", "-encoding", "UTF-8", "-Xmaxerrs", "1000", "-d", str(temp / "classes")]
        if classpath:
            command.extend(["-classpath", classpath])
        subprocess.run([*command, "@"+str(args)], check=True)


def installation_paths(installation):
    for app in (installation / "Application", installation):
        templates = app / "resources" / "instantgenerator" / "java"
        for command in ("InstantGenerator.bat", "InstantGenerator.cmd", "InstantGenerator.sh"):
            launcher = app / "scripts" / command
            if launcher.is_file() and (templates / "JavaClass.vm").is_file():
                return launcher, templates
    raise SystemExit("Không tìm thấy scripts/InstantGenerator và resources/instantgenerator/java trong thư mục Visual Paradigm.")


def java_model(project,include_bootstrap=False):
    query = """
        WITH RECURSIVE scope(id, kind, name, package) AS (
            SELECT ID, MODEL_TYPE, NAME, NAME FROM MODEL_ELEMENT
            WHERE MODEL_TYPE = 'Package' AND PARENT_ID IS NULL AND NAME IN ('techzone'__BOOTSTRAP__)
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
    query=query.replace('__BOOTSTRAP__',",'com'" if include_bootstrap else '')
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
    parser.add_argument("--compile", action="store_true", help="Bắt buộc javac kiểm tra mã sinh trước khi xuất")
    parser.add_argument("--javac", type=Path, help="javac của JDK21 (mặc định lấy từ PATH)")
    parser.add_argument("--classpath", default="", help="Dependency classpath của dự án cho javac")
    parser.add_argument("--mode",choices=("design","implementation"),default="design",help="design: skeleton review; implementation: đầy đủ Java lưu trong VPP")
    args = parser.parse_args()

    output=implementation_output(args.out) if args.mode=='implementation' else args.out.resolve()
    if args.mode=='design':require_review_output(output)
    compiler = args.javac or (Path(os.environ['JAVA_HOME'])/'bin'/('javac.exe' if os.name=='nt' else 'javac') if os.environ.get('JAVA_HOME') else None) or shutil.which("javac")
    must_compile=args.compile or args.mode=='implementation'
    if must_compile and not compiler:
        raise SystemExit("Cần JDK21: truyền --javac hoặc thêm javac vào PATH.")
    if must_compile:
        version=subprocess.run([str(compiler),'-version'],capture_output=True,text=True,encoding='utf8',check=True)
        if not re.search(r'\bjavac\s+21(?:\.|\s|$)',version.stdout+version.stderr):raise SystemExit('Implementation generation requires a JDK21 compiler')
    launcher, stock_templates = installation_paths(args.vp.resolve())
    project = args.project.resolve(strict=True)
    implementation=None
    if args.mode=='implementation':
        from TechZone_Implementation_Model import load,canonical_java,sha
        implementation,units,embedded_templates=load(project)
        expected={Path(e['path']):e['literals'] for e in implementation['units']}
    else:expected = java_model(project)
    classpath=args.classpath or (prepare_dependencies() if implementation else '')
    with tempfile.TemporaryDirectory(prefix="techzone-vp-java-") as scratch:
        temp = Path(scratch)
        safe_project = temp / project.name
        shutil.copyfile(project, safe_project)
        templates = temp / "java-templates"
        if implementation:
            templates.mkdir()
            for name,body in embedded_templates.items():(templates/name).write_bytes(body)
        else:shutil.copytree(stock_templates, templates)

        # VP 18.1 can write an enum twice, ending with JavaClass.vm.
        # Delegate that rendering to the same enum template used by VP.
        if not implementation:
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
            "-lang", "Java", "-template", str(templates), "-package", ','.join(implementation['packages']) if implementation else "techzone",
        ]
        if launcher.suffix.lower() == ".sh":
            command.insert(0, "bash")
        generation = subprocess.run(command, cwd=launcher.parent,
            env={**os.environ, "HEADLESS": "true", "JAVA_TOOL_OPTIONS": "-Dfile.encoding=UTF-8"},
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding='utf8', errors='replace')
        print(generation.stdout, end='', flush=True)
        generation.check_returncode()
        validate_generator_log(generation.stdout)

        count = verify_java(generated, expected)
        if implementation:
            for path,source in units.items():
                if canonical_java((generated/path).read_bytes())!=source:raise SystemExit('Implementation output changed code or encoding: '+str(path))
        if must_compile:
            compile_java(generated, compiler, classpath)
        changed = publish_implementation(generated,output,expected,args.overwrite) if implementation else publish_java(generated, output, expected, args.overwrite)
    print(f"Đã kiểm tra {len(expected)} file Java và literal của {count} enum UML.")
    print(f"Đã ghi {changed} file Java vào {output}.")


if __name__ == "__main__":
    main()
