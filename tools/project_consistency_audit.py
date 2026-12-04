"""Read-only inventory of current Java/VPP/PostgreSQL/report contracts.

Checks structure and enum literals automatically. Diagram behavior still requires
manual review and executable regression; this tool does not claim a semantic proof.
"""
from pathlib import Path
import argparse,collections,hashlib,importlib.util,json,re,sqlite3,subprocess,sys

ROOT=Path(__file__).resolve().parents[1]


def module(name,file):
    spec=importlib.util.spec_from_file_location(name,ROOT/file);m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m


def database_sql(text):
    row=json.loads(subprocess.run(['docker','inspect','techzone-demo-postgres-1'],capture_output=True,text=True,check=True).stdout)[0]
    if row['Config']['Labels'].get('techzone.demo.root')!=ROOT.as_posix():raise ValueError('Refuse an unrelated database container')
    r=subprocess.run(['docker','exec','-i','techzone-demo-postgres-1','psql','-XAt','-v','ON_ERROR_STOP=1','-U','techzone_app','-d','techzone_demo'],input=text,text=True,encoding='utf8',capture_output=True,check=True)
    return r.stdout.strip()


def physical_schema():
    return json.loads(database_sql("""
    SELECT json_build_object('tables',(SELECT json_agg(json_build_object('name',t.table_name,
     'columns',(SELECT json_agg(json_build_object('name',c.column_name,'udt',c.udt_name,'nullable',c.is_nullable='YES',
       'length',c.character_maximum_length,'precision',c.numeric_precision,'scale',c.numeric_scale) ORDER BY c.ordinal_position)
       FROM information_schema.columns c WHERE c.table_schema='public' AND c.table_name=t.table_name),
     'constraints',(SELECT coalesce(json_agg(json_build_object('name',con.conname,'kind',con.contype,'definition',pg_get_constraintdef(con.oid))),'[]'::json)
       FROM pg_constraint con WHERE con.conrelid=('public.'||quote_ident(t.table_name))::regclass)) ORDER BY t.table_name)
     FROM information_schema.tables t WHERE t.table_schema='public' AND t.table_type='BASE TABLE'),
     'foreignKeys',(SELECT json_agg(json_build_object('from',child.relname,'to',parent.relname,'onDelete',con.confdeltype,
       'columns',(SELECT json_agg(a.attname ORDER BY k.n) FROM unnest(con.conkey) WITH ORDINALITY k(attnum,n)
         JOIN pg_attribute a ON a.attrelid=con.conrelid AND a.attnum=k.attnum),
       'refColumns',(SELECT json_agg(a.attname ORDER BY k.n) FROM unnest(con.confkey) WITH ORDINALITY k(attnum,n)
         JOIN pg_attribute a ON a.attrelid=con.confrelid AND a.attnum=k.attnum)))
       FROM pg_constraint con JOIN pg_class child ON child.oid=con.conrelid JOIN pg_namespace ns ON ns.oid=child.relnamespace
       JOIN pg_class parent ON parent.oid=con.confrelid WHERE con.contype='f' AND ns.nspname='public'));
    """))


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--evidence-dir',type=Path,required=True);a=p.parse_args();e=a.evidence_dir.resolve()
    if not e.is_relative_to(ROOT/'out/reports') or e.exists():raise ValueError('Use a new evidence directory under out/reports')
    e.mkdir(parents=True);schema=physical_schema();(e/'physical-schema.json').write_text(json.dumps(schema,indent=2),encoding='utf8')
    project=ROOT/'docs/reference/vpp/TechZone_Design_ORM.vpp';expected=module('generator','tools/TechZone_Generate_Java.py').java_model(project,include_bootstrap=True)
    erd=module('erd','tools/TechZone_Catalog_ERD.py')
    with sqlite3.connect(project.resolve().as_uri()+'?mode=ro',uri=True) as db:
        erd.validate(db,schema)
        declared_java_types=db.execute("""WITH RECURSIVE java_scope(id,kind) AS (
          SELECT ID,MODEL_TYPE FROM MODEL_ELEMENT WHERE MODEL_TYPE='Package' AND PARENT_ID IS NULL AND NAME IN ('techzone','com')
          UNION ALL SELECT m.ID,m.MODEL_TYPE FROM MODEL_ELEMENT m JOIN java_scope p ON m.PARENT_ID=p.id
          WHERE p.kind IN ('Package','Class','Interface','Enumeration'))
          SELECT count(*) FROM java_scope WHERE kind IN ('Class','Interface','Enumeration')""").fetchone()[0]
        diagrams=[dict(name=n,type=t) for n,t in db.execute('select NAME,DIAGRAM_TYPE from DIAGRAM order by NAME')]
        definitions=[dict(name=n,type=t,definition=d) for n,t,d in db.execute('select NAME,MODEL_TYPE,cast(DEFINITION as text) from MODEL_ELEMENT')
                     if t in ('ActivityAction','Message','InteractionLifeLine','ActivityDecisionNode')]
        operation_count=0;operation_missing=[]
        for relative in expected:
            for mid,parent,definition in db.execute("select ID,PARENT_ID,cast(DEFINITION as text) from MODEL_ELEMENT where NAME=? and MODEL_TYPE in ('Class','Interface','Enumeration')",(relative.stem,)).fetchall():
                packages=[]
                while parent:
                    row=db.execute('select PARENT_ID,NAME from MODEL_ELEMENT where ID=?',(parent,)).fetchone()
                    if not row:break
                    parent,name=row;packages.insert(0,str(name))
                if '/'.join(packages)!=relative.parent.as_posix():continue
                operations=re.findall(r'"([^"\\]+)":Operation \{',definition)
                operation_count+=len(operations)
                source=(ROOT/'src/main/java'/relative).read_text('utf8')
                for name in operations:
                    if not re.search(r'\b'+re.escape(name)+r'\s*\(',source):operation_missing.append(dict(type=relative.as_posix(),operation=name))
    (e/'diagram-inventory.json').write_text(json.dumps(diagrams,ensure_ascii=False,indent=2),encoding='utf8')
    (e/'diagram-elements.json').write_text(json.dumps(definitions,ensure_ascii=False,indent=2),encoding='utf8')
    java=list((ROOT/'src/main/java').rglob('*.java'));fqns=collections.defaultdict(list);forbidden=[];stubs=[]
    for file in java:
        text=file.read_text('utf8');package=re.search(r'^package\s+([\w.]+);',text,re.M)[1]
        fqns[package+'.'+file.stem].append(file.relative_to(ROOT).as_posix())
        for line,content in enumerate(text.splitlines(),1):
            if 'throw new UnsupportedOperationException' in content:stubs.append(dict(file=file.relative_to(ROOT).as_posix(),line=line))
            if package.startswith('techzone.domain.') and re.search(r'^import\s+(org\.springframework|techzone\.(application|presentation|infrastructure))',content):
                forbidden.append(dict(file=file.relative_to(ROOT).as_posix(),line=line,importText=content))
    missing=[];enum_errors=[]
    for relative,literals in expected.items():
        source=ROOT/'src/main/java'/relative
        if not source.exists():missing.append(relative.as_posix());continue
        if literals:
            text=re.sub(r'/\*.*?\*/|//[^\n]*','',source.read_text('utf8'),flags=re.S)
            header=text.split('{',1)[1].split(';',1)[0].split('}',1)[0]
            actual=re.findall(r'\b[A-Z][A-Z_0-9]*\b',header)
            if actual!=literals:enum_errors.append(dict(type=relative.as_posix(),uml=literals,java=actual))
    duplicates={k:v for k,v in fqns.items() if len(v)>1}
    # python-docx is a documented documentation/test dependency, not a startup prerequisite.
    from docx import Document
    report=Document(ROOT/'docs/reference/TechZone_Report.docx')
    text='\n'.join([f'P{i:04d} {p.text}' for i,p in enumerate(report.paragraphs)]+[
        f'T{n:03d} '+ ' | '.join(cell.text for cell in row.cells) for n,table in enumerate(report.tables) for row in table.rows])
    (e/'report-extracted.txt').write_text(text,encoding='utf8')
    result=dict(javaProductionFiles=len(java),vppJavaTypes=len(expected),vppTopLevelJavaTypes=len(expected),
        vppNestedJavaTypes=declared_java_types-len(expected),vppDeclaredJavaTypes=declared_java_types,vppEnums=sum(bool(v) for v in expected.values()),
        vppEnumLiterals=sum(len(v) for v in expected.values()),databaseTables=len(schema['tables']),
        databaseColumns=sum(len(t['columns']) for t in schema['tables']),foreignKeys=len(schema['foreignKeys']),
        physicalVppValidation=True,missingModeledSources=missing,enumMismatches=enum_errors,duplicateFqn=duplicates,
        forbiddenDomainImports=forbidden,stubSites=stubs,nativeDiagramCount=len(diagrams),wordTables=len(report.tables),
        modeledOperationNameCount=operation_count,modeledOperationNamesMissing=operation_missing,
        limitation='Structural checks; behavior reviewed manually against Activity/Sequence and fresh test evidence. Future-use-case stubs are not new scope.')
    (e/'design-review.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf8')
    hashes={f.relative_to(ROOT).as_posix():hashlib.sha256(f.read_bytes()).hexdigest() for f in [project,ROOT/'docs/reference/TechZone_Report.docx',ROOT/'docs/reference/TechZone_PostgreSQL.sql',*java]}
    (e/'source-design-sha256.json').write_text(json.dumps(hashes,indent=2),encoding='utf8')
    print(json.dumps({k:v for k,v in result.items() if k not in ('stubSites','limitation')},ensure_ascii=True));assert not(missing or enum_errors or duplicates or forbidden or operation_missing)

if __name__=='__main__':main()
