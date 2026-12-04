"""Implementation round trip stored in VPP, using VP's tagged-value template API.

UML diagrams alone do not contain Spring/JDBC bodies. This explicit snapshot stores
the implemented compilation unit on its native classifier, with checksums and a
signature fingerprint. Generation never reads Java from the existing source tree.
"""
from contextlib import closing
from pathlib import Path,PurePosixPath
import argparse,gzip,hashlib,json,re,sqlite3
import xml.etree.ElementTree as ET
from TechZone_Rebuild_ERD import fresh_id
from TechZone_Repair_Java_Model import add_child,type_field

MANIFEST='techzone-codegen/implementation-v1.json'
UNIT_TAG='techzone.java.unit'
META_TAG='techzone.java.metadata'
TEMPLATE='''#if($class.hasTaggedValue("techzone.java.unit"))
$class.getTaggedValue("techzone.java.unit").getValue().getName()##
#else
TECHZONE_IMPLEMENTATION_MISSING
#end
'''
TEMPLATES={name:TEMPLATE.encode('utf8') for name in ('JavaClass.vm','JavaEnum.vm')}
KINDS=('Class','Interface','Enumeration')


def sha(value):return hashlib.sha256(value).hexdigest()
def canonical_java(value):return value.decode('utf-8-sig').replace('\r\n','\n').replace('\r','\n').encode('utf8')
def native_quote(value):return '"'+value.replace('\\','\\\\').replace('"','\\"')+'"'


def value_end(text,start):
    """End of a native VP value; multiline strings preserve real newlines."""
    pairs={'{':'}','(':')'};stack=[];quoted=False;i=start
    while i<len(text):
        c=text[i]
        if quoted:
            if c=='\\':i+=2;continue
            if c=='"':
                quoted=False
                if not stack:return i+1
        elif c=='"':quoted=True
        elif c in pairs:stack.append(pairs[c])
        elif stack and c==stack[-1]:
            stack.pop()
            if not stack:return i+1
        elif not stack and c==';':return i
        i+=1
    raise ValueError('Unterminated VP value')


def properties(body):
    i=body.index('{')+1
    while i<len(body):
        while i<len(body) and body[i].isspace():i+=1
        if i==len(body) or body[i]=='}':return
        match=re.match(r'(\w+)=',body[i:])
        if not match:raise ValueError('Malformed native property near '+body[i:i+50])
        start=i;key=match[1];i+=match.end();end=value_end(body,i)
        if end>=len(body) or body[end]!=';':raise ValueError('Missing native property terminator')
        yield key,start,end+1,body[i:end]
        i=end+1


def native_unquote(value):
    if not value.startswith('"') or not value.endswith('"'):raise ValueError('Expected native text')
    result=[];i=1
    while i<len(value)-1:
        if value[i]=='\\' and i+1<len(value)-1 and value[i+1] in ('\\','"'):result.append(value[i+1]);i+=2
        else:result.append(value[i]);i+=1
    return ''.join(result)


def read_tags(body):
    prop=next((v for k,a,b,v in properties(body) if k=='taggedValues'),None)
    if prop is None:return {}
    tags={}
    for match in re.finditer(r'\{[^:\s{}]+:"([^"\\]+)":TaggedValue\s*\{',prop):
        end=value_end(prop,match.end()-1)
        node=prop[match.start()+1:end]
        value=next((v for k,a,b,v in properties(node) if k=='value_string'),None)
        if value is not None:tags[match[1]]=native_unquote(value)
    return tags


def replace_tags(body,updates):
    old=read_tags(body);old.update(updates)
    current=next(((a,b) for k,a,b,v in properties(body) if k=='taggedValues'),None)
    if current:body=body[:current[0]]+body[current[1]:]
    entries=[]
    for key,value in old.items():
        entries.append('{'+fresh_id()+':'+native_quote(key)+':TaggedValue {\n\t\t\t\ttype=4;\n\t\t\t\tvalue_string='+native_quote(value)+';\n\t\t\t\t_modelEditable=T;\n\t\t\t\t_modelViews=NULL;\n\t\t\t}}')
    text='\ttaggedValues={'+fresh_id()+':"":TaggedValueContainer {\n\t\t_modelEditable=T;\n\t\t_modelViews=NULL;\n\t\tChild=(\n\t\t\t'+',\n\t\t\t'.join(entries)+'\n\t\t);\n\t}};\n'
    return body.replace('\n','\n'+text,1)


def records(db):
    return {i:dict(kind=k,parent=p,name=n,body=b) for i,k,p,n,b in db.execute('select ID,MODEL_TYPE,PARENT_ID,NAME,cast(DEFINITION as text) from MODEL_ELEMENT')}


def ancestry(rows,mid,key):
    result=[];seen=set()
    while mid:
        if mid in seen:raise ValueError('Cyclic model containment')
        seen.add(mid);result.insert(0,rows[mid][key]);mid=rows[mid]['parent']
    return result


def structure_hash(rows,mid):
    """Java structure only: ignore layout, documentation and VP save timestamps."""
    result=[]
    descendants=[i for i,r in rows.items() if r['kind'] in KINDS and mid in ancestry(rows,i,'parent')]
    for identifier in [mid,*sorted(descendants,key=lambda i:'.'.join(ancestry(rows,i,'name')))]:
        row=rows[identifier];body=row['body']
        for key,start,end,value in reversed(list(properties(body))):
            if key in ('taggedValues','documentation','documentation_plain','_modelViews'):body=body[:start]+body[end:]
        names=re.findall(r'\{[^:\s{}]+:"([^"\\]+)":(Attribute|Operation|Parameter|EnumerationLiteral)\s*\{',body)
        fields=re.findall(r'(?m)^\s*(type_string|type|returnType_string|returnType|scope|visibility|typeModifier|bindedType_string|javaStatic|javaFinal|abstract|multiplicity)=(.*?);\s*$',body)
        result.append((row['kind'],'.'.join(ancestry(rows,identifier,'name')),names,fields))
    return sha(json.dumps(result,sort_keys=True,ensure_ascii=False).encode('utf8'))


def embed(project,source_root,inventory):
    if project.with_name('.'+project.name+'.lck').exists():raise ValueError('Close this project in Visual Paradigm first')
    files={p.relative_to(source_root).as_posix():canonical_java(p.read_bytes()) for p in source_root.rglob('*.java')}
    if not files:raise ValueError('No implementation source to embed')
    with closing(sqlite3.connect(project)) as db,db:
        rows=records(db)
        def qualified(mid):return '.'.join(ancestry(rows,mid,'name'))
        def put(mid):
            r=rows[mid];db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(r['body'].encode('utf8'),mid))
        packages={qualified(i):i for i,r in rows.items() if r['kind']=='Package'}
        def package(name):
            if name in packages:return packages[name]
            parent=package(name.rsplit('.',1)[0]) if '.' in name else None
            mid=fresh_id();short=name.rsplit('.',1)[-1]
            body=mid+':'+native_quote(short)+':Package {\n\t_modelEditable=T;\n\t_modelViews=NULL;\n}'
            rows[mid]=dict(kind='Package',parent=parent,name=short,body=body);packages[name]=mid
            db.execute('insert into MODEL_ELEMENT(ID,MODEL_TYPE,PARENT_ID,NAME,DEFINITION) values(?,?,?,?,?)',(mid,'Package',parent,short,body.encode()))
            if parent:
                rows[parent]['body']=add_child(rows[parent]['body'],'<'+address(mid)+'>');put(parent)
            else:
                root=db.execute('select ROOT_MODEL_ELEMENTS_DEFINITION from PROJECT_INFO').fetchone()[0]
                db.execute('update PROJECT_INFO set ROOT_MODEL_ELEMENTS_DEFINITION=?',(add_child(root,'<'+mid+'>'),))
            return mid
        def address(mid):
            ids=[]
            while mid:ids.insert(0,mid);mid=rows[mid]['parent']
            return ':'.join(ids)
        types={qualified(i):i for i,r in rows.items() if r['kind'] in KINDS}
        # VP represents Java interfaces as Class + JavaClassCodeDetail.javaInterface.
        for fqn,mid in types.items():
            if fqn in inventory and inventory[fqn]['kind']=='INTERFACE' and rows[mid]['kind']=='Interface':
                rows[mid]['kind']='Class';rows[mid]['body']=rows[mid]['body'].replace(':Interface {',':Class {',1)
                rows[mid]['body']=rows[mid]['body'].replace('\n','\n\tjavaDetail={'+fresh_id()+':"":JavaClassCodeDetail {\n\t\tjavaInterface=T;\n\t\t_modelEditable=T;\n\t\t_modelViews=NULL;\n\t}};\n',1)
                db.execute("update MODEL_ELEMENT set MODEL_TYPE='Class' where ID=?",(mid,));put(mid)
        added=[]
        for fqn,item in sorted(inventory.items(),key=lambda x:(x[0].count('.'),x[0])):
            top=fqn
            while inventory[top]['owner']:top=inventory[top]['owner']
            path=top.replace('.','/')+'.java'
            if path not in files or fqn in types:continue
            parent=types[item['owner']] if item['owner'] else package(fqn.rsplit('.',1)[0])
            mid=fresh_id();name=fqn.rsplit('.',1)[-1];kind='Enumeration' if item['kind']=='ENUM' else 'Class'
            body=mid+':'+native_quote(name)+':'+kind+' {\n\t_modelEditable=T;\n\t_modelViews=NULL;\n\tdocumentation_plain='+native_quote('Implementation support '+fqn+'; code stored in the top-level compilation unit. No new business use case or ORM mapping.')+';\n'
            if item['kind']=='INTERFACE':body+='\tjavaDetail={'+fresh_id()+':"":JavaClassCodeDetail {\n\t\tjavaInterface=T;\n\t\t_modelEditable=T;\n\t\t_modelViews=NULL;\n\t}};\n'
            fields=[]
            for field in item['fields']:fields.append('{'+fresh_id()+':'+native_quote(field['name'])+':Attribute {\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n'+type_field('type_string',field['type'],'\t\t\t')+'\t\t}}')
            for literal in item['literals']:fields.append('{'+fresh_id()+':'+native_quote(literal)+':EnumerationLiteral {\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n\t\t}}')
            if fields:body+='\tChild=(\n\t\t'+',\n\t\t'.join(fields)+'\n\t);\n'
            body+='}'
            rows[mid]=dict(kind=kind,parent=parent,name=name,body=body);types[fqn]=mid;added.append(fqn)
            db.execute('insert into MODEL_ELEMENT(ID,MODEL_TYPE,PARENT_ID,NAME,DEFINITION) values(?,?,?,?,?)',(mid,kind,parent,name,body.encode()))
            rows[parent]['body']=add_child(rows[parent]['body'],'<'+address(mid)+'>');put(parent)
        manifest=dict(schemaVersion=1,kind='TECHZONE_IMPLEMENTATION',javaRelease=21,packages=['techzone','com.techzone.bootstrap'],units=[],templates={n:sha(b) for n,b in TEMPLATES.items()})
        for path,source in sorted(files.items()):
            fqn=path[:-5].replace('/','.');mid=types[fqn]
            metadata=dict(path=path,sha256=sha(source),structureSha256=structure_hash(rows,mid),kind=inventory[fqn]['kind'],literals=inventory[fqn]['literals'])
            rows[mid]['body']=replace_tags(rows[mid]['body'],{UNIT_TAG:source.decode('utf8'),META_TAG:json.dumps(metadata,sort_keys=True)})
            put(mid);manifest['units'].append(dict(fqn=fqn,**metadata))
        def store(path,body):db.execute("insert into PROJECT_FILE(PATH,CONTENT,STATUS) values(?,?,'n') on conflict(PATH) do update set CONTENT=excluded.CONTENT,STATUS='u'",(path,body))
        for name,body in TEMPLATES.items():store('techzone-codegen/templates/'+name,body)
        store(MANIFEST,json.dumps(manifest,indent=2).encode('utf8'))
        row=db.execute("select CONTENT from PROJECT_FILE where PATH='codeSync.settings'").fetchone()
        if row:
            options=ET.fromstring(gzip.decompress(row[0]))
            options.find('TextFileEncodingUseSystemDefault').set('value','false');options.find('TextFileEncoding').set('value','UTF-8')
            store('codeSync.settings',gzip.compress(ET.tostring(options,encoding='utf8',xml_declaration=True),mtime=0))
        assert db.execute('pragma integrity_check').fetchone()==('ok',)
    return dict(units=len(files),declaredTypes=len(inventory),addedTypes=added)


def load(project):
    with closing(sqlite3.connect(project.resolve().as_uri()+'?mode=ro',uri=True)) as db:
        row=db.execute('select CONTENT from PROJECT_FILE where PATH=?',(MANIFEST,)).fetchone()
        if not row:raise ValueError('VPP has no implementation bundle; capture the implementation first')
        manifest=json.loads(row[0]);rows=records(db)
        if manifest.get('schemaVersion')!=1 or manifest.get('kind')!='TECHZONE_IMPLEMENTATION' or manifest.get('javaRelease')!=21:raise ValueError('Unsupported implementation bundle')
        types={'.'.join(ancestry(rows,i,'name')):i for i,r in rows.items() if r['kind'] in KINDS}
        units={};paths=set()
        for entry in manifest['units']:
            path=PurePosixPath(entry['path']);fqn=entry['fqn']
            if path.is_absolute() or '..' in path.parts or path.as_posix()!=fqn.replace('.','/')+'.java' or not fqn.startswith(('techzone.','com.techzone.bootstrap.')):raise ValueError('Invalid implementation path')
            if path.as_posix().casefold() in paths:raise ValueError('Duplicate implementation path')
            paths.add(path.as_posix().casefold());mid=types[fqn];tags=read_tags(rows[mid]['body'])
            source=tags[UNIT_TAG].encode('utf8');metadata=json.loads(tags[META_TAG])
            if any(metadata.get(k)!=entry[k] for k in ('path','sha256','structureSha256','kind')) or sha(source)!=entry['sha256']:raise ValueError('Implementation checksum mismatch: '+fqn)
            if structure_hash(rows,mid)!=entry['structureSha256']:raise ValueError('UML structure changed without implementation synchronization: '+fqn)
            units[Path(path.as_posix())]=source
        templates={}
        for name,expected in manifest['templates'].items():
            if name not in TEMPLATES:raise ValueError('Unexpected implementation template')
            body=db.execute('select CONTENT from PROJECT_FILE where PATH=?',('techzone-codegen/templates/'+name,)).fetchone()[0]
            if sha(body)!=expected:raise ValueError('Implementation template checksum mismatch')
            templates[name]=body
        return manifest,units,templates


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--project',required=True,type=Path);p.add_argument('--source-root',required=True,type=Path);p.add_argument('--inventory',required=True,type=Path);p.add_argument('--report',required=True,type=Path);a=p.parse_args()
    result=embed(a.project,a.source_root,json.loads(a.inventory.read_text('utf8')));load(a.project);a.report.write_text(json.dumps(result,indent=2),encoding='utf8');print(json.dumps(result,indent=2))
