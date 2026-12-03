#!/usr/bin/env python3
"""Validate VP table mapping against a PostgreSQL schema manifest; add a catalog ERD.

Input is a COPY of the existing project after VP ReverseDDL has merged the
portable table/FK definitions. Never exports Java or overwrites a project.
PostgreSQL-specific CHECK/default/trigger semantics remain in canonical SQL.
"""
import argparse
import json
from pathlib import Path
import re
import sqlite3
from contextlib import closing
from TechZone_Rebuild_ERD import (assign, value, fresh_id, short_address,
                                 reshape_table, reshape_link, route_foreign_keys,
                                 verify_class_mapping, GROUPS)

NAME = 'TechZone - Catalog Intake and Governance ERD'
GROUPS_CATALOG = (
    ('catalog_environment', 'catalog_import_batch', 'catalog_import_item', 'catalog_index_refresh'),
    ('product', 'catalog_product_identity', 'product_variant', 'catalog_variant_provenance',
     'catalog_commercial_decision'),
    ('technical_spec', 'technical_spec_verification', 'catalog_verified_at_correction',
     'catalog_image', 'catalog_image_asset', 'catalog_image_binding'),
)


def add_field(text, key, val):
    if re.search(r'^\t' + re.escape(key) + '=', text, re.M):
        return assign(text, key, val)
    return text.replace('\n', f'\n\t{key}={val};\n', 1)


def validate(db, schema):
    tables = {n: (i, t) for i, n, t in db.execute(
        "SELECT ID, NAME, CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT WHERE MODEL_TYPE='DBTable'")}
    assert set(tables) == {t['name'] for t in schema['tables']}, 'Table mismatch'
    columns = {}
    for table in schema['tables']:
        name = table['name']
        found = {n: (i, body) for i, n, body in re.findall(
            r'\{([^:\s]+):"([^"]+)":DBColumn \{(.*?)\n\t\t\}\}', tables[name][1], re.S)}
        assert set(found) == {c['name'] for c in table['columns']}, f'Columns: {name}'
        for col in table['columns']:
            body = found[col['name']][1]
            nullable = re.search(r'\bnullable=([TF]);', body)
            assert nullable and (nullable[1] == 'T') == col['nullable'], f'Nullable: {name}.{col["name"]}'
            type_name = re.search(r'\btypeName="([^"]+)";', body)
            # VP omits typeName for its default INTEGER type.
            typ = type_name[1] if type_name else 'INTEGER'
            expected = {'int8':'BIGINT', 'int4':'INTEGER', 'varchar':'VARCHAR', 'bpchar':'CHAR',
                        'numeric':'DECIMAL', 'bool':'BOOLEAN', 'text':'TEXT',
                        'timestamp':'TIMESTAMP', 'timestamptz':'TIMESTAMP'}[col['udt']]
            assert typ == expected, f'Type: {name}.{col["name"]}: {typ}/{expected}'
            if col['length']:
                assert f'length={col["length"]};' in body, f'Length: {name}.{col["name"]}'
            if col['udt'] == 'numeric':
                assert f'length={col["precision"]};' in body and f'scale={col["scale"]};' in body
            columns[(tables[name][0], found[col['name']][0])] = (name, col['name'])
        for constraint in table['constraints']:
            if constraint['kind'] == 'p':
                names = re.search(r'\(([^)]+)\)', constraint['definition'])[1].replace(' ', '').split(',')
                assert set(names) == {n for n, (_, b) in found.items() if 'primaryKey=T;' in b}, f'PK: {name}'
        unique = {(n,) for n,(_,b) in found.items() if re.search(r'\n\t\t\tunique=T;', b)}
        names_by_id = {i:n for n,(i,_) in found.items()}
        for block in re.findall(r':DBIndex \{(.*?)\n\t\t\}\}', tables[name][1], re.S):
            if 'unique=T;' in block:
                unique.add(tuple(names_by_id[c] for c in re.findall(r'<[^$>]+\$([^>]+)>', block)))
        expected_unique = {tuple(re.search(r'\(([^)]+)\)', c['definition'])[1].replace(' ', '').split(','))
                           for c in table['constraints'] if c['kind']=='u'}
        assert unique == expected_unique, f'UNIQUE: {name}'
    by_id = {i: n for n, (i, _) in tables.items()}
    expected_details = {(f['from'], f['to'], tuple(sorted(zip(f['columns'], f['refColumns'])))):f for f in schema['foreignKeys']}
    actual = set()
    for identifier, text in db.execute("SELECT ID, CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT WHERE MODEL_TYPE='DBForeignKey'"):
        parent = short_address(value(text, 'fromModel'))
        child = short_address(value(text, 'toModel'))
        pairs = []
        for (table_id, col_id), (table_name, col_name) in columns.items():
            if table_id != child:
                continue
            table_text = tables[table_name][1]
            col_body = re.search(r'\{' + re.escape(col_id) + r':"[^"]+":DBColumn \{(.*?)\n\t\t\}\}', table_text, re.S)[1]
            for block in re.findall(r':DBForeignKeyConstraint \{(.*?)\n\t\t\t\t\}\}', col_body, re.S):
                fk = re.search(r'foreignKey=(<[^>]+>);', block)
                ref = re.search(r'refColumn=<([^$>]+)\$([^>]+)>;', block)
                if fk and short_address(fk[1]) == identifier:
                    assert ref and ref[1] == parent, (identifier, by_id[child], by_id[parent], ref[0] if ref else None)
                    pairs.append((col_name, columns[(ref[1], ref[2])][1]))
        assert pairs, f'Missing FK column mapping {identifier}'
        key = (by_id[child], by_id[parent], tuple(sorted(pairs)))
        actual.add(key)
        deletion = {'a':'No action','c':'Cascade','r':'Restrict','n':'Set null','d':'Set default'}[expected_details[key]['onDelete']]
        assert value(text, 'onDelete') == json.dumps(deletion), f'ON DELETE: {identifier}'
    expected = {(f['from'], f['to'], tuple(sorted(zip(f['columns'], f['refColumns'])))) for f in schema['foreignKeys']}
    assert actual == expected, f'FK mismatch: {actual ^ expected}'
    verify_class_mapping(db, {i for n, (i, _) in tables.items() if n in {n for g in GROUPS for n in g}})
    assert db.execute('PRAGMA integrity_check').fetchone() == ('ok',)
    return tables


def build(db, schema):
    # Some legacy ORM foreign keys point to UML attributes instead of DBColumns.
    # Resolve those references from the actual PostgreSQL child/parent columns.
    records = {n:(i,t) for i,n,t in db.execute("SELECT ID,NAME,CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT WHERE MODEL_TYPE='DBTable'")}
    ids = {i:n for n,(i,_) in records.items()}
    column_ids = {(n, col):i for n,(_,t) in records.items() for i,col in re.findall(r'\{([^:\s]+):"([^"]+)":DBColumn \{',t)}
    fks = {i:(ids[short_address(value(t,'toModel'))], ids[short_address(value(t,'fromModel'))])
           for i,t in db.execute("SELECT ID,CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT WHERE MODEL_TYPE='DBForeignKey'")}
    fk_deletions = {}
    for name,(table_id,text) in records.items():
        def fix_column(m):
            colname=m[2]
            def fix_fk(f):
                fk_id=short_address(re.search(r'foreignKey=(<[^>]+>);',f[0])[1])
                child,parent=fks[fk_id]
                candidates=[fk for fk in schema['foreignKeys'] if fk['from']==name==child and fk['to']==parent and colname in fk['columns']]
                assert len(candidates)==1, (name,colname,fk_id)
                fk=candidates[0]
                fk_deletions[fk_id] = fk['onDelete']
                ref=fk['refColumns'][fk['columns'].index(colname)]
                return re.sub(r'refColumn=<[^>]+>;',f'refColumn=<{records[parent][0]}${column_ids[(parent,ref)]}>;',f[0])
            return re.sub(r':DBForeignKeyConstraint \{.*?\n\t\t\t\t\}\}',fix_fk,m[0],flags=re.S)
        text=re.sub(r'\{([^:\s]+):"([^"]+)":DBColumn \{.*?\n\t\t\}\}',fix_column,text,flags=re.S)
        db.execute('UPDATE MODEL_ELEMENT SET DEFINITION=? WHERE ID=?',(text.encode(),table_id))
    for fk_id, deletion in fk_deletions.items():
        text = db.execute('SELECT CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT WHERE ID=?',(fk_id,)).fetchone()[0]
        text = add_field(text, 'onDelete', json.dumps({'a':'No action','c':'Cascade','r':'Restrict','n':'Set null','d':'Set default'}[deletion]))
        db.execute('UPDATE MODEL_ELEMENT SET DEFINITION=? WHERE ID=?',(text.encode(),fk_id))
    tables = validate(db, schema)
    assert not db.execute('SELECT 1 FROM DIAGRAM WHERE NAME=?', (NAME,)).fetchone(), 'Diagram already exists'
    old = db.execute("SELECT * FROM DIAGRAM WHERE NAME='TechZone - Complete Domain ERD'").fetchone()
    template_table = db.execute("SELECT CAST(DEFINITION AS TEXT) FROM DIAGRAM_ELEMENT WHERE DIAGRAM_ID=? AND SHAPE_TYPE='DBTable' LIMIT 1", (old[0],)).fetchone()[0]
    template_fk = db.execute("SELECT CAST(DEFINITION AS TEXT) FROM DIAGRAM_ELEMENT WHERE DIAGRAM_ID=? AND SHAPE_TYPE='DBForeignKey' LIMIT 1", (old[0],)).fetchone()[0]
    names = {n for g in GROUPS_CATALOG for n in g}
    by_id = {i: n for n, (i, _) in tables.items() if n in names}
    relationships = {}
    definitions = dict(db.execute('SELECT ID, CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT'))
    for i, in db.execute("SELECT ID FROM MODEL_ELEMENT WHERE MODEL_TYPE='DBForeignKey'"):
        ends = tuple(short_address(value(definitions[i], k)) for k in ('fromModel', 'toModel'))
        if all(end in by_id for end in ends):
            relationships[i] = tuple(by_id[e] for e in ends)
    assert len(names) == 15 and len(relationships) == 14
    boxes = {}
    for x, group in enumerate(GROUPS_CATALOG):
        y = 3
        for n in group:
            h = (34 + 19 * tables[n][1].count(':DBColumn {') + 15) // 16
            boxes[n] = (3 + 42*x, y, 29, h)
            y += h + 9
    routes = route_foreign_keys(boxes, relationships)
    diagram_id = fresh_id()
    shape_ids = {i: fresh_id() for i in set(by_id) | set(relationships)}
    def make_view(model, shape):
        text = definitions[model]
        match = re.search(r'\n\t_modelViews=(NULL|\(.*?\n\t\));', text, re.S)
        assert match, model
        current = match[1]
        entry = f'{{{fresh_id()}:"View":ModelView {{\n\t\t\tcontainer=<{diagram_id}>;\n\t\t\tview="{shape}";\n\t\t}}}}'
        new = f'(\n\t\t{entry}\n\t)' if current == 'NULL' else current.rstrip()[:-1].rstrip() + ',\n\t\t' + entry + '\n\t)'
        text = text[:match.start(1)] + new + text[match.end(1):]
        if model not in {tables[n][0] for n in ('product','product_variant','technical_spec')}:
            text = add_field(text, '_masterViewId', json.dumps(shape))
        db.execute('UPDATE MODEL_ELEMENT SET DEFINITION=? WHERE ID=?', (text.encode(), model))
    for model, shape in shape_ids.items():
        is_table = model in by_id
        name = by_id[model] if is_table else db.execute('SELECT NAME FROM MODEL_ELEMENT WHERE ID=?', (model,)).fetchone()[0]
        text = template_table if is_table else template_fk
        text = re.sub(r'^[^\n]+', f'{shape}:{json.dumps(name)}:' + ('DBTable' if is_table else 'DBForeignKey') + ' {', text, count=1)
        text = assign(text, 'metaModelElement', f'<{model}>' if is_table else f'<01fdzAWGAqACDR67:CsS.UQWFYEASDh5c:{model}>')
        if is_table:
            text = reshape_table(text, boxes[name])
        else:
            a, b = relationships[model]
            text = assign(text, '_fromShape', f'<{diagram_id}:{shape_ids[tables[a][0]]}>')
            text = assign(text, '_toShape', f'<{diagram_id}:{shape_ids[tables[b][0]]}>')
            text = reshape_link(text, routes[model], boxes[a], boxes[b])
        db.execute('INSERT INTO DIAGRAM_ELEMENT VALUES(?,?,?,?,?,?,?,?)',
                   (shape, 'DBTable' if is_table else 'DBForeignKey', diagram_id, model, None, None, None, text.encode()))
        make_view(model, shape)
    diagram = re.sub(r'^[^\n]+', f'{diagram_id}:"{NAME}":ERDiagram {{', old[4].decode(), count=1)
    start, end = diagram.index('\n\tChild=('), diagram.index('\n\t);', diagram.index('\n\tChild=(')) + 5
    diagram = diagram[:start] + '\n\tChild=(\n\t\t' + ',\n\t\t'.join(f'<{diagram_id}:{s}>' for s in shape_ids.values()) + '\n\t);' + diagram[end:]
    diagram = assign(diagram, 'transitFrom', 'NULL')
    diagram = assign(diagram, 'documentation', json.dumps('Catalog operational extension: 12 operational tables plus shared Product, ProductVariant and TechnicalSpec. 14 links in this view; project totals 45 tables / 57 FKs. REVIEW and source provenance never attest technical facts. verified_at remains nullable; collected_at is collection time. Commercial approval is independent. Watch category remains REVIEW. Licensed image manifest is not an embedding index. PostgreSQL CHECK/default/index/trigger semantics are authoritative in TechZone_PostgreSQL.sql.'))
    db.execute('INSERT INTO DIAGRAM VALUES(?,?,?,?,?)', (diagram_id, old[1], None, NAME, diagram.encode()))
    root = db.execute('SELECT DIAGRAMS_DEFINITION FROM PROJECT_INFO').fetchone()[0]
    root = root.replace('\n\tChild=(', f'\n\tChild=(\n\t\t<{diagram_id}>,', 1)
    db.execute('UPDATE PROJECT_INFO SET DIAGRAMS_DEFINITION=?', (root,))
    # Retain SQL-specific constraints/defaults visibly as model documentation.
    for table in schema['tables']:
        i = tables[table['name']][0]
        text = db.execute('SELECT CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT WHERE ID=?', (i,)).fetchone()[0]
        note = 'PostgreSQL constraints: ' + '; '.join(c['definition'] for c in table['constraints'])
        defaults = {c['name']:c['default'] for c in table['columns'] if c['default'] is not None}
        note += '\nDefaults: ' + json.dumps(defaults, ensure_ascii=True)
        if table['name'] == 'technical_spec':
            note += '\nverified_at is nullable. TechAPI import writes NULL; deliberate technical review creates an attestation. collected_at belongs to provenance, not verification. RAM/STORAGE use decimal GB.'
        if table['name'] in ('product', 'mobile_accessory'):
            note += '\nWatch/smartwatch has no approved subtype mapping; REVIEW until TechZone decides. Do not mutate a shared Product subtype through one variant.'
        text = add_field(text, 'documentation_plain', json.dumps(note))
        db.execute('UPDATE MODEL_ELEMENT SET DEFINITION=? WHERE ID=?', (text.encode(), i))
    validate(db, schema)
    return diagram_id


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--project', type=Path, required=True)
    p.add_argument('--schema', type=Path, required=True)
    p.add_argument('--out', type=Path)
    args = p.parse_args()
    schema = json.loads(args.schema.read_text(encoding='utf-8-sig'))
    with closing(sqlite3.connect(args.project.resolve().as_uri() + '?mode=ro', uri=True)) as source:
        if args.out:
            if args.out.exists():
                p.error('Output already exists')
            with closing(sqlite3.connect(args.out)) as db:
                source.backup(db)
                with db:
                    print('Created', build(db, schema))
        else:
            validate(source, schema)
    print(f"PASS: {len(schema['tables'])} tables, columns/types/nullability/PKs, {len(schema['foreignKeys'])} FK column mappings; 36 original ORM classes")


if __name__ == '__main__':
    main()
