"""Persist the implementation template, exact unit selection and UTF-8 for VP GUI.

This configures Instant Generator itself; it does not generate or recover Java.
"""
from contextlib import closing
from pathlib import Path
import argparse
import base64
import datetime
import gzip
import json
import re
import sqlite3
import uuid
import xml.etree.ElementTree as ET

from TechZone_Implementation_Model import (load, records, sha, properties, value_end,
    native_unquote, native_quote, read_tags, replace_tags, META_TAG, MANIFEST, structure_hash)

SETTINGS = 'InstantGeneratorPane/'


def unpack(value):
    return gzip.decompress(value) if value.startswith(b'\x1f\x8b') else value


def property_value(value):
    result = []
    for char in value:
        if char in '\\:=#! ': result.append('\\' + char)
        elif char == '\n': result.append('\\n')
        elif char == '\r': result.append('\\r')
        elif char == '\t': result.append('\\t')
        elif ord(char) > 127:
            encoded = char.encode('utf-16-be')
            result.extend('\\u' + encoded[i:i+2].hex() for i in range(0, len(encoded), 2))
        else: result.append(char)
    return ''.join(result)


def update_properties(body, updates):
    lines = unpack(body).decode('latin1').splitlines()
    keys = '|'.join(re.escape(key) for key in updates)
    lines = [line for line in lines if line and not re.match(r'^\s*(?:' + keys + r')\s*[=:]', line)]
    lines.extend(key + '=' + property_value(value) for key, value in updates.items())
    return ('\n'.join(lines) + '\n').encode('ascii')


def generic_type(node):
    """Retain the complete UML type expression without VP's recursive binding."""
    values = {key: value for key, start, end, value in properties(node)}
    base = native_unquote(values['bindedType_string'])
    details = values.get('details', '')
    arguments = []; position = 0
    while True:
        match = re.search(r'\{[^:\s{}]+:"":TemplateTypeBindDetails\s*\{', details[position:])
        if not match: break
        start = position + match.start()
        end = value_end(details, position + match.end() - 1)
        argument = next(value for key, a, z, value in properties(details[start+1:end]) if key == 'arguments')
        arguments.append(generic_type(argument[1:-1]))
        position = end
    return base + ('<' + ', '.join(arguments) + '>' if arguments else '') + (
        native_unquote(values['typeModifier']) if 'typeModifier' in values else '')


def normalize_parameter_generics(rows):
    changed = []
    for mid, row in rows.items():
        if row['kind'] not in ('Class', 'Interface', 'Enumeration'): continue
        body = row['body']
        matches = list(re.finditer(r'\{[^:\s{}]+:"[^"\\]*":Parameter\s*\{', body))
        for match in reversed(matches):
            end = value_end(body, match.end() - 1)
            node = body[match.start()+1:end]; props = list(properties(node))
            binding = next((value for key, a, z, value in props if key == 'templateTypeBindInfo'), None)
            if binding is None: continue
            typ = generic_type(binding[1:-1])
            if not any(key == 'type_string' for key, a, z, value in props):
                raise ValueError('Unsupported generic parameter representation')
            for key, a, z, value in reversed(props):
                if key == 'templateTypeBindInfo': node = node[:a] + node[z:]
                elif key == 'type_string': node = node[:a] + 'type_string=' + native_quote(typ) + ';' + node[z:]
            body = body[:match.start()+1] + node + body[end:]
            changed.append(dict(classifier=row['name'], type=typ))
        row['body'] = body
    return changed


def configure(project, repo):
    project, repo = project.resolve(), repo.resolve()
    if project.with_name('.' + project.name + '.lck').exists():
        raise ValueError('Close this project in Visual Paradigm first')
    manifest, units, templates = load(project)
    template_dir = repo / 'tools/codegen/java-implementation'
    for name, content in templates.items():
        if (template_dir / name).read_bytes() != content:
            raise ValueError('GUI template differs from the VPP bundle: ' + name)
    output = repo / 'src/main/java'
    with closing(sqlite3.connect(project)) as db:
        rows = records(db)
        before_bodies = {mid: row['body'] for mid, row in rows.items()}
        normalized = normalize_parameter_generics(rows)
        if normalized:
            from TechZone_Implementation_Model import ancestry
            types = {'.'.join(ancestry(rows, mid, 'name')): mid for mid, row in rows.items()
                     if row['kind'] in ('Class', 'Interface', 'Enumeration')}
            for entry in manifest['units']:
                mid = types[entry['fqn']]; fingerprint = structure_hash(rows, mid)
                if fingerprint == entry['structureSha256']: continue
                entry['structureSha256'] = fingerprint
                metadata = json.loads(read_tags(rows[mid]['body'])[META_TAG])
                metadata['structureSha256'] = fingerprint
                rows[mid]['body'] = replace_tags(rows[mid]['body'], {META_TAG: json.dumps(metadata, sort_keys=True)})
        project_id = str(db.execute('select ID from PROJECT_INFO').fetchone()[0])
        xml = ET.Element('InstantGeneratorSettings')
        for key, value in [('version', '20120831'), ('selectedTab', '1'),
                           ('language', 'Java'), ('outputPath', str(output))]:
            ET.SubElement(xml, key).text = value
        # VP persists every checked node: packages alone do not select their
        # descendants, while leaf classifiers alone flatten output folders.
        roots = {entry['fqn'].split('.')[0] for entry in manifest['units']}
        children = {}
        for mid, row in rows.items():
            if row['kind'] in ('Package', 'Class', 'Interface', 'Enumeration'):
                children.setdefault(row['parent'], []).append(mid)
        def select(mid):
            ET.SubElement(xml, 'element', id=mid, projectId=project_id)
            for child in children.get(mid, []): select(child)
        for mid in children.get(None, []):
            if rows[mid]['name'] in roots: select(mid)
        paths = [SETTINGS + suffix for suffix in ('Generators/Java', 'generalOptions', 'save.prop')]
        old = {path: db.execute('select CONTENT,STATUS from PROJECT_FILE where PATH=?', (path,)).fetchone()
               for path in paths}
        changes = {
            paths[0]: update_properties(old[paths[0]][0] if old[paths[0]] else b'', {
                'java-template': 'true', 'generate-dependencies': 'true',
                # Concrete implementations are already explicitly modeled.
                # Synthesizing inherited abstract operations duplicates them.
                'implement-abstract-operations': 'false',
                'template-path': str(template_dir),
                'generate-ant-build-file': 'false'}),
            paths[1]: update_properties(old[paths[1]][0] if old[paths[1]] else b'', {
                'using_default_encoding': 'false', 'encoding': 'UTF-8'}),
            paths[2]: ET.tostring(xml, encoding='utf-8', xml_declaration=True),
        }
        changed = [path for path in paths if old[path] is None or unpack(old[path][0]) != changes[path]]
        if not changed and not normalized:
            return dict(changed=False, units=len(units), template=str(template_dir), output=str(output))
        stamp = datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%S') + '-' + uuid.uuid4().hex[:8]
        journal = repo / 'out/codegen/recovery' / stamp / 'gui-settings.json'
        journal.parent.mkdir(parents=True)
        with closing(sqlite3.connect(journal.parent / 'project-before.vpp')) as backup:
            db.backup(backup)
        receipt = dict(status='PREPARED', project=str(project), projectSha256Before=sha(project.read_bytes()),
                       previous={path: None if old[path] is None else dict(
                           contentBase64=base64.b64encode(old[path][0]).decode(), status=old[path][1])
                           for path in changed})
        journal.write_text(json.dumps(receipt, indent=2), encoding='utf8')
        try:
            with db:
                for mid, row in rows.items():
                    if row['body'] != before_bodies[mid]:
                        db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?', (row['body'].encode('utf8'), mid))
                if normalized:
                    db.execute("update PROJECT_FILE set CONTENT=?,STATUS='u' where PATH=?",
                               (json.dumps(manifest, indent=2).encode('utf8'), MANIFEST))
                for path in changed:
                    db.execute("insert into PROJECT_FILE(PATH,CONTENT,STATUS) values(?,?,'n') "
                               "on conflict(PATH) do update set CONTENT=excluded.CONTENT,STATUS='u'",
                               (path, changes[path]))
                assert db.execute('pragma integrity_check').fetchone() == ('ok',)
            receipt['status'] = 'CONFIGURED'
        except BaseException:
            receipt['status'] = 'ROLLED_BACK'
            raise
        finally:
            journal.write_text(json.dumps(receipt, indent=2), encoding='utf8')
    load(project)
    return dict(changed=True, units=len(units), normalizedParameters=normalized,
                template=str(template_dir), output=str(output), journal=str(journal))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--project', type=Path, required=True)
    parser.add_argument('--repo', type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    print(json.dumps(configure(args.project, args.repo), indent=2, ensure_ascii=False))
